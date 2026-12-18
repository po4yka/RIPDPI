use super::*;
use crate::types::DEFAULT_FAKE_TLS;
use crate::util::{read_u16, read_u24};

#[allow(dead_code)]
mod rust_packet_seeds {
    use crate as ripdpi_packets;

    include!(concat!(env!("CARGO_MANIFEST_DIR"), "/tests/rust_packet_seeds.rs"));
}

#[test]
fn parse_tls_extracts_default_fake_sni() {
    assert!(is_tls_client_hello(DEFAULT_FAKE_TLS));
    assert_eq!(parse_tls(DEFAULT_FAKE_TLS), Some(&b"www.wikipedia.org"[..]));
}

#[test]
fn tls_marker_info_tracks_sni_and_extensions_offsets() {
    let markers = tls_marker_info(DEFAULT_FAKE_TLS).expect("parse tls markers");

    assert_eq!(&DEFAULT_FAKE_TLS[markers.host_start..markers.host_end], b"www.wikipedia.org");
    assert_eq!(markers.host_start, markers.sni_ext_start + 5);
    assert!(markers.ext_len_start < markers.sni_ext_start);
    assert_eq!(markers.ech_ext_start, None);
}

#[test]
fn tls_marker_info_exposes_ech_extension_boundary() {
    let ech = rust_packet_seeds::tls_client_hello_ech();
    let markers = tls_marker_info(&ech).expect("parse ech tls markers");
    let ech_offset = markers.ech_ext_start.expect("ech offset");

    assert_eq!(&ech[ech_offset..ech_offset + 2], &[0xfe, 0x0d]);
    assert!(markers.ext_len_start < ech_offset);
    assert_eq!(markers.host_start, markers.sni_ext_start + 5);
}

#[test]
fn tls_marker_info_rejects_truncated_sni_payload() {
    let markers = tls_marker_info(DEFAULT_FAKE_TLS).expect("original tls markers");
    let mut truncated = DEFAULT_FAKE_TLS.to_vec();
    truncated.truncate(markers.host_start + 4);

    assert!(tls_marker_info(&truncated).is_none());
}

#[test]
fn tls_sni_requires_valid_nested_lengths_and_host_type() {
    let original = include_bytes!("../../tests/fixtures/curl_tls13_example_com.bin");
    let markers = tls_marker_info(original).expect("fixture SNI");
    let sni = markers.sni_ext_start;
    let mut cases = Vec::new();

    let mut short_extension = original.to_vec();
    short_extension[sni - 2..sni].copy_from_slice(&5u16.to_be_bytes());
    cases.push(short_extension);

    let mut short_list = original.to_vec();
    short_list[sni..sni + 2].copy_from_slice(&3u16.to_be_bytes());
    cases.push(short_list);

    let mut oversized_list = original.to_vec();
    oversized_list[sni..sni + 2].copy_from_slice(&u16::MAX.to_be_bytes());
    cases.push(oversized_list);

    let mut unknown_name_type = original.to_vec();
    unknown_name_type[sni + 2] = 1;
    cases.push(unknown_name_type);

    let mut empty_host = original.to_vec();
    empty_host[sni + 3..sni + 5].copy_from_slice(&0u16.to_be_bytes());
    cases.push(empty_host);

    for mut malformed in cases {
        let before = malformed.clone();
        assert_eq!(parse_tls(&malformed), None);
        assert_eq!(randomize_tls_sni_seeded_inplace(&mut malformed, 7), -1);
        assert_eq!(malformed, before);
    }
}

#[test]
fn randomize_tls_sni_preserves_valid_host_length() {
    let original = parse_tls(DEFAULT_FAKE_TLS).expect("original tls sni").to_vec();
    let mutation = randomize_tls_sni_seeded_like_c(DEFAULT_FAKE_TLS, 7);
    let randomized = parse_tls(&mutation.bytes).expect("randomized tls sni").to_vec();

    assert_eq!(mutation.rc, 0);
    assert_eq!(randomized.len(), original.len());
    assert_ne!(randomized, original);
    assert!(randomized.iter().all(|byte| byte.is_ascii_lowercase() || byte.is_ascii_digit() || *byte == b'.'));
}

#[test]
fn duplicate_tls_session_id_uses_original_when_compatible() {
    let source = DEFAULT_FAKE_TLS.to_vec();
    let mut fake = DEFAULT_FAKE_TLS.to_vec();
    let sid_len = fake[43] as usize;
    fake[44..44 + sid_len].fill(b'Z');

    let mutation = duplicate_tls_session_id_like_c(&fake, &source);

    assert_eq!(mutation.rc, 0);
    assert_eq!(&mutation.bytes[44..44 + mutation.bytes[43] as usize], &source[44..44 + source[43] as usize]);
}

#[test]
fn duplicate_tls_session_id_rejects_incompatible_lengths() {
    let mut source = DEFAULT_FAKE_TLS.to_vec();
    source[43] = source[43].saturating_sub(1);

    let mutation = duplicate_tls_session_id_like_c(DEFAULT_FAKE_TLS, &source);

    assert_eq!(mutation.rc, -1);
    assert_eq!(mutation.bytes, DEFAULT_FAKE_TLS);
}

#[test]
fn tune_tls_padding_size_can_grow_and_shrink_default_fake() {
    let grown = tune_tls_padding_size_like_c(DEFAULT_FAKE_TLS, DEFAULT_FAKE_TLS.len() + 12);
    // The default fake carries 6 padding bytes; only those can be removed.
    let shrunk = tune_tls_padding_size_like_c(DEFAULT_FAKE_TLS, DEFAULT_FAKE_TLS.len() - 6);
    let overshrunk = tune_tls_padding_size_like_c(DEFAULT_FAKE_TLS, DEFAULT_FAKE_TLS.len() - 7);

    assert_eq!(grown.rc, 0);
    assert_eq!(grown.bytes.len(), DEFAULT_FAKE_TLS.len() + 12);
    assert_eq!(parse_tls(&grown.bytes), Some(&b"www.wikipedia.org"[..]));

    assert_eq!(shrunk.rc, 0);
    assert_eq!(shrunk.bytes.len(), DEFAULT_FAKE_TLS.len() - 6);
    assert_eq!(parse_tls(&shrunk.bytes), Some(&b"www.wikipedia.org"[..]));

    assert_eq!(overshrunk.rc, -1);
    assert_eq!(overshrunk.bytes, DEFAULT_FAKE_TLS);
}

/// Strictly walk a single-record ClientHello: every declared length must match
/// the bytes present. Returns the extension types in order.
fn strict_client_hello_extension_types(buf: &[u8]) -> Result<Vec<u16>, String> {
    let record_len = read_u16(buf, 3).ok_or("no record header")?;
    let handshake_len = read_u24(buf, 6).ok_or("no handshake header")?;
    if record_len + 5 != buf.len() || handshake_len + 4 != record_len {
        return Err(format!("record {record_len} / handshake {handshake_len} vs {} bytes", buf.len()));
    }
    let ext_len_offset = crate::tls_nom::parse_client_hello_record(buf).ok_or("unparsable")?.ext_len_offset;
    let ext_len = read_u16(buf, ext_len_offset).ok_or("no extension block")?;
    if ext_len_offset + 2 + ext_len != buf.len() {
        return Err(format!("extension block {ext_len} does not end the record"));
    }
    let mut cursor = ext_len_offset + 2;
    let mut types = Vec::new();
    while cursor < buf.len() {
        let kind = read_u16(buf, cursor).ok_or("cut extension header")? as u16;
        let len = read_u16(buf, cursor + 2).ok_or("cut extension header")?;
        cursor += 4 + len;
        if cursor > buf.len() {
            return Err(format!("extension {kind:#06x} overruns the block by {}", cursor - buf.len()));
        }
        if types.contains(&kind) {
            return Err(format!("extension {kind:#06x} repeats"));
        }
        types.push(kind);
    }
    Ok(types)
}

/// Captured profiles whose declared lengths match their bytes (BigsizeIana
/// declares oversized lengths on purpose; GoogleChromeHrr shares GoogleChrome).
const CAPTURED_TLS_FAKE_PROFILES: [crate::fake_profiles::TlsFakeProfile; 5] = {
    use crate::fake_profiles::TlsFakeProfile::*;
    [IanaFirefox, GoogleChrome, VkChrome, SberbankChrome, RutrackerKyber]
};

#[test]
fn tune_tls_padding_size_shrink_keeps_extensions_well_formed() {
    for profile in CAPTURED_TLS_FAKE_PROFILES {
        let input = crate::fake_profiles::tls_fake_profile_bytes(profile);
        strict_client_hello_extension_types(input).unwrap_or_else(|err| panic!("{profile:?} template: {err}"));
        for target in [250, 300, 400, 500, input.len() - 1] {
            let mutation = tune_tls_padding_size_like_c(input, target);
            if mutation.rc == 0 {
                assert_eq!(mutation.bytes.len(), target, "{profile:?} -> {target}");
                strict_client_hello_extension_types(&mutation.bytes)
                    .unwrap_or_else(|err| panic!("{profile:?} -> {target}: {err}"));
            } else {
                assert_eq!(mutation.bytes, input, "{profile:?} -> {target}");
            }
        }
    }
}

#[test]
fn tune_tls_padding_size_shrink_without_padding_drops_whole_ech_extension() {
    let input = crate::fake_profiles::tls_fake_profile_bytes(crate::fake_profiles::TlsFakeProfile::GoogleChrome);
    let mut expected_types = strict_client_hello_extension_types(input).expect("template");
    assert!(!expected_types.contains(&0x0015), "template has no padding to shrink");
    expected_types.retain(|kind| *kind != 0xfe0d);
    expected_types.push(0x0015);

    let mutation = tune_tls_padding_size_like_c(input, 517);

    assert_eq!(mutation.rc, 0);
    assert_eq!(mutation.bytes.len(), 517);
    assert_eq!(strict_client_hello_extension_types(&mutation.bytes), Ok(expected_types));
    assert_eq!(parse_tls(&mutation.bytes), parse_tls(input));
}

#[test]
fn padencap_tls_updates_padding_and_lengths() {
    let mutation = padencap_tls_like_c(DEFAULT_FAKE_TLS, 24);
    let parsed = crate::tls_nom::parse_client_hello_record(&mutation.bytes).expect("nom parse");
    let pad_offs = crate::tls_nom::find_extension_offset(&parsed, 0x0015).expect("padding ext");
    let pad_len = read_u16(&mutation.bytes, pad_offs + 2).expect("pad len");

    assert_eq!(mutation.rc, 0);
    assert_eq!(mutation.bytes.len(), DEFAULT_FAKE_TLS.len());
    assert_eq!(read_u16(DEFAULT_FAKE_TLS, 3).unwrap() + 24, read_u16(&mutation.bytes, 3).unwrap());
    assert_eq!(read_u16(DEFAULT_FAKE_TLS, pad_offs + 2).unwrap() + 24, pad_len);
    assert_eq!(parse_tls(&mutation.bytes), Some(&b"www.wikipedia.org"[..]));
}

proptest::proptest! {
    #[test]
    fn parse_tls_never_panics(data in proptest::collection::vec(proptest::prelude::any::<u8>(), 0..1024)) {
        let _ = is_tls_client_hello(&data);
        let _ = is_tls_server_hello(&data);
        let _ = parse_tls(&data);
        let _ = tls_session_id_mismatch(&data, &data);
    }
}

/// Use `tls-parser` as an independent oracle to extract the SNI hostname
/// from a TLS record. Returns `None` when the record is malformed or does
/// not contain an SNI extension.
fn extract_sni_via_tls_parser(data: &[u8]) -> Option<Vec<u8>> {
    use tls_parser::{TlsMessage, TlsMessageHandshake, parse_tls_plaintext};

    let (_, record) = parse_tls_plaintext(data).ok()?;
    for msg in &record.msg {
        if let TlsMessage::Handshake(TlsMessageHandshake::ClientHello(ch)) = msg
            && let Some(ext_data) = ch.ext
        {
            let (_, exts) = tls_parser::parse_tls_client_hello_extensions(ext_data).ok()?;
            for ext in &exts {
                if let tls_parser::TlsExtension::SNI(sni_list) = ext {
                    for (name_type, name) in sni_list {
                        if *name_type == tls_parser::SNIType::HostName {
                            return Some(name.to_vec());
                        }
                    }
                }
            }
        }
    }
    None
}

/// Strategy that produces structurally valid TLS ClientHello records with
/// random but well-formed fields, exercising the parser on inputs that
/// look like real TLS traffic with varied field sizes.
fn arb_client_hello() -> impl proptest::strategy::Strategy<Value = Vec<u8>> {
    use proptest::collection::vec as arb_vec;
    use proptest::prelude::*;

    // Hostname: 3..=63 ASCII lowercase letters/dots, must contain at least
    // one dot, must not start/end with dot, no consecutive dots.
    let hostname_strategy = arb_vec(
        prop_oneof![
            8 => b'a'..=b'z',
            1 => Just(b'.'),
        ],
        3..=63usize,
    )
    .prop_filter("hostname must contain at least one dot", |h| h.contains(&b'.'))
    .prop_filter("hostname must not start or end with dot", |h| h[0] != b'.' && h[h.len() - 1] != b'.')
    .prop_filter("hostname must not have consecutive dots", |h| !h.windows(2).any(|w| w[0] == b'.' && w[1] == b'.'));

    (
        arb_vec(any::<u8>(), 32..=32usize), // random (32 bytes)
        0..=32u8,                           // session_id length
        arb_vec(any::<u8>(), 32..=32usize), // session_id bytes pool
        1..=15u16,                          // cipher_suites pair count
        arb_vec(any::<u8>(), 30..=30usize), // cipher_suites bytes pool
        1..=3u8,                            // compression_methods length
        arb_vec(any::<u8>(), 3..=3usize),   // compression_methods bytes pool
        hostname_strategy,
        0..=50usize, // padding extension data length
    )
        .prop_map(|(random, sid_len, sid_pool, cs_pairs, cs_pool, comp_len, comp_pool, hostname, pad_len)| {
            let mut buf = Vec::with_capacity(512);

            // TLS record header (5 bytes) -- placeholder lengths
            buf.extend_from_slice(&[0x16, 0x03, 0x01, 0x00, 0x00]);

            // Handshake header
            buf.push(0x01); // ClientHello type
            buf.extend_from_slice(&[0x00, 0x00, 0x00]); // placeholder length

            // Client version: TLS 1.2
            buf.extend_from_slice(&[0x03, 0x03]);

            // Random (32 bytes)
            buf.extend_from_slice(&random);

            // Session ID
            let sid_actual_len = sid_len as usize;
            buf.push(sid_len);
            buf.extend_from_slice(&sid_pool[..sid_actual_len]);

            // Cipher suites
            let cs_byte_len = (cs_pairs as usize) * 2;
            buf.extend_from_slice(&(cs_byte_len as u16).to_be_bytes());
            buf.extend_from_slice(&cs_pool[..cs_byte_len]);

            // Compression methods (first byte is always 0x00 = null)
            let comp_actual_len = comp_len as usize;
            buf.push(comp_len);
            buf.push(0x00);
            if comp_actual_len > 1 {
                buf.extend_from_slice(&comp_pool[..comp_actual_len - 1]);
            }

            // Extensions block
            let ext_block_start = buf.len();
            buf.extend_from_slice(&[0x00, 0x00]); // placeholder extensions length

            // SNI extension (type 0x0000)
            let host_len = hostname.len() as u16;
            let sni_list_len: u16 = 1 + 2 + host_len;
            let sni_ext_data_len: u16 = 2 + sni_list_len;
            buf.extend_from_slice(&0x0000u16.to_be_bytes());
            buf.extend_from_slice(&sni_ext_data_len.to_be_bytes());
            buf.extend_from_slice(&sni_list_len.to_be_bytes());
            buf.push(0x00); // host_name type
            buf.extend_from_slice(&host_len.to_be_bytes());
            buf.extend_from_slice(&hostname);

            // Optional padding extension (type 0x0015)
            if pad_len > 0 {
                buf.extend_from_slice(&0x0015u16.to_be_bytes());
                buf.extend_from_slice(&(pad_len as u16).to_be_bytes());
                buf.resize(buf.len() + pad_len, 0x00);
            }

            // Patch extensions length
            let ext_data_len = (buf.len() - ext_block_start - 2) as u16;
            buf[ext_block_start..ext_block_start + 2].copy_from_slice(&ext_data_len.to_be_bytes());

            // Patch handshake length (bytes 6-8)
            let hs_body_len = (buf.len() - 9) as u32;
            buf[6] = (hs_body_len >> 16) as u8;
            buf[7] = (hs_body_len >> 8) as u8;
            buf[8] = hs_body_len as u8;

            // Patch record length (bytes 3-4)
            let record_payload_len = (buf.len() - 5) as u16;
            buf[3..5].copy_from_slice(&record_payload_len.to_be_bytes());

            buf
        })
}

// ── randomize_tls_seeded_like_c ──────────────────────────────────

#[test]
fn randomize_tls_seeded_changes_random_and_key_share() {
    let mutation = randomize_tls_seeded_like_c(DEFAULT_FAKE_TLS, 42);
    assert_eq!(mutation.rc, 0);
    assert_eq!(mutation.bytes.len(), DEFAULT_FAKE_TLS.len());
    // Random field (bytes 11-43) should differ from original
    assert_ne!(&mutation.bytes[11..43], &DEFAULT_FAKE_TLS[11..43]);
    // Session ID should differ (bytes 44..44+sid_len)
    let sid_len = DEFAULT_FAKE_TLS[43] as usize;
    assert_ne!(&mutation.bytes[44..44 + sid_len], &DEFAULT_FAKE_TLS[44..44 + sid_len]);
    // SNI should be preserved
    assert_eq!(parse_tls(&mutation.bytes), Some(&b"www.wikipedia.org"[..]));
}

#[test]
fn randomize_tls_seeded_is_deterministic() {
    let a = randomize_tls_seeded_like_c(DEFAULT_FAKE_TLS, 42);
    let b = randomize_tls_seeded_like_c(DEFAULT_FAKE_TLS, 42);
    assert_eq!(a.bytes, b.bytes);
}

#[test]
fn randomize_tls_seeded_different_seeds_differ() {
    let a = randomize_tls_seeded_like_c(DEFAULT_FAKE_TLS, 1);
    let b = randomize_tls_seeded_like_c(DEFAULT_FAKE_TLS, 2);
    assert_ne!(a.bytes, b.bytes);
}

#[test]
fn randomize_tls_seeded_handles_short_input() {
    let mutation = randomize_tls_seeded_like_c(&[0x16, 0x03, 0x01], 1);
    assert_eq!(mutation.rc, 0);
    assert_eq!(mutation.bytes, &[0x16, 0x03, 0x01]);
}

// ── change_tls_sni_seeded_like_c ──────────────────────────────────

#[test]
fn change_tls_sni_replaces_hostname() {
    use crate::fake_profiles::{TlsFakeProfile, tls_fake_profile_bytes};
    let input = tls_fake_profile_bytes(TlsFakeProfile::GoogleChrome);
    let new_host = b"test.example.com";
    let capacity = input.len() + 100; // extra room
    let mutation = change_tls_sni_seeded_like_c(input, new_host, capacity, 42);
    assert_eq!(mutation.rc, 0);
    let sni = parse_tls(&mutation.bytes);
    // The SNI should contain bytes derived from new_host (copy_name_seeded may alter slightly)
    assert!(sni.is_some(), "SNI should be extractable after change");
    assert_eq!(sni.unwrap().len(), new_host.len(), "SNI length should match new host length");
}

/// Independent walker: record, handshake, random, session id, ciphers,
/// compression, then the extension list. Returns the SNI and the extension types.
fn walk_sni(bytes: &[u8]) -> Option<(Vec<u8>, Vec<u16>)> {
    let u16_at = |at: usize| Some(usize::from(u16::from_be_bytes([*bytes.get(at)?, *bytes.get(at + 1)?])));
    let mut at = 5 + 4 + 2 + 32;
    at += 1 + usize::from(*bytes.get(at)?);
    at += 2 + u16_at(at)?;
    at += 1 + usize::from(*bytes.get(at)?);
    let end = at + 2 + u16_at(at)?;
    if end != bytes.len() {
        return None;
    }
    at += 2;
    let (mut sni, mut kinds) = (None, Vec::new());
    while at < end {
        let (kind, len) = (u16_at(at)?, u16_at(at + 2)?);
        if at + 4 + len > end {
            return None;
        }
        if kind == 0 {
            let name_len = u16_at(at + 4 + 3)?;
            sni = Some(bytes.get(at + 9..at + 9 + name_len)?.to_vec());
        }
        kinds.push(u16::try_from(kind).ok()?);
        at += 4 + len;
    }
    Some((sni?, kinds))
}

#[test]
fn change_tls_sni_rewrites_every_builtin_fake_profile() {
    use crate::fake_profiles::{TlsFakeProfile::*, tls_fake_profile_bytes};
    let profiles = [
        CompatDefault,
        IanaFirefox,
        GoogleChrome,
        GoogleChromeHrr,
        VkChrome,
        SberbankChrome,
        RutrackerKyber,
        BigsizeIana,
    ];
    for profile in profiles {
        let input = tls_fake_profile_bytes(profile);
        let original_sni_len = parse_tls(input).expect("profile SNI").len();
        for host in [&b"a.io"[..], b"www.iana.org", b"a-much-longer-decoy.example.net"] {
            for capacity in [input.len(), input.len() + 64] {
                let out = change_tls_sni_seeded_like_c(input, host, capacity, 3);
                let ctx = format!("{profile:?} host={} cap={capacity}", String::from_utf8_lossy(host));
                if out.rc != 0 {
                    // Only a host that outgrows the original SNI plus the spare capacity may be refused.
                    let spare = capacity - input.len();
                    assert!(host.len() > original_sni_len + spare, "{ctx}: rc={}", out.rc);
                    assert_eq!(out.bytes, input, "{ctx}: failure must keep input");
                    continue;
                }
                let (sni, kinds) = walk_sni(&out.bytes).unwrap_or_else(|| panic!("{ctx}: output not well-formed"));
                assert_eq!(sni.len(), host.len(), "{ctx}");
                assert_eq!(read_u16(&out.bytes, 3).unwrap(), out.bytes.len() - 5, "{ctx}");
                assert_eq!(read_u24(&out.bytes, 6).unwrap() + 4, read_u16(&out.bytes, 3).unwrap(), "{ctx}");
                assert!(out.bytes.len() <= capacity, "{ctx}");
                // A shorter host frees bytes; a padding extension absorbs them so the length
                // is kept. Profiles without padding may end up shorter than the capacity.
                // A cut padding extension is dropped, so cut fakes are exempt.
                let fits_record = read_u16(input, 3) == Some(input.len() - 5);
                if fits_record && capacity == input.len() && host.len() < 8 && kinds.contains(&0x0015) {
                    assert_eq!(out.bytes.len(), capacity, "{ctx}");
                }
            }
        }
    }
}

/// Extension spans `(type, start, end)` of a well-formed ClientHello record.
fn strict_ext_spans(bytes: &[u8]) -> Option<Vec<(usize, usize, usize)>> {
    let u16_at = |at: usize| Some(usize::from(*bytes.get(at)?) << 8 | usize::from(*bytes.get(at + 1)?));
    if bytes.len() < 9 || u16_at(3)? != bytes.len() - 5 || read_u24(bytes, 6)? + 4 != bytes.len() - 5 {
        return None;
    }
    let mut at = 43 + *bytes.get(43)? as usize + 1;
    at += 2 + u16_at(at)?;
    at += 1 + *bytes.get(at)? as usize;
    let list_len = u16_at(at)?;
    at += 2;
    if at + list_len != bytes.len() {
        return None;
    }
    let mut spans = Vec::new();
    while at < bytes.len() {
        let end = at + 4 + u16_at(at + 2)?;
        if end > bytes.len() {
            return None;
        }
        spans.push((u16_at(at)?, at, end));
        at = end;
    }
    Some(spans)
}

#[test]
fn change_tls_sni_drops_a_cut_extension_instead_of_shortening_it() {
    use crate::fake_profiles::{TlsFakeProfile::GoogleChrome, tls_fake_profile_bytes};
    let base = tls_fake_profile_bytes(GoogleChrome);
    let original_sni_len = parse_tls(base).expect("profile SNI").len();
    let host = vec![b'x'; original_sni_len];
    let spans = strict_ext_spans(base).expect("profile is well-formed");
    let sni_index = spans.iter().position(|span| span.0 == 0).expect("SNI extension");
    let padding = spans.iter().position(|span| span.0 == 0x0015 && span.2 - span.1 > 6);
    let body_index = spans
        .iter()
        .rposition(|span| span.0 != 0x0015 && span.2 - span.1 > 6)
        .filter(|index| *index > sni_index)
        .expect("extension after SNI");
    let mut cases = Vec::new();
    for into_header in 1..=3 {
        cases.push((body_index, spans[body_index].1 + into_header));
    }
    cases.push((body_index, spans[body_index].1 + 6));
    if let Some(index) = padding.filter(|index| *index > sni_index) {
        cases.push((index, spans[index].1 + 6));
    }
    for (cut_index, cut_at) in cases {
        // Drop the bytes after the cut, keep every declared length.
        let cut = &base[..cut_at];
        let ctx = format!("cut ext {:#06x} at {cut_at}", spans[cut_index].0);
        let out = change_tls_sni_seeded_like_c(cut, &host, cut.len(), 3);
        assert_eq!(out.rc, 0, "{ctx}");
        let out_spans = strict_ext_spans(&out.bytes).unwrap_or_else(|| panic!("{ctx}: output not well-formed"));
        assert_eq!(out.bytes.len(), spans[cut_index].1, "{ctx}: output ends where the cut extension began");
        assert!(out_spans.iter().all(|span| span.0 != spans[cut_index].0), "{ctx}: cut extension kept");
        assert_eq!(parse_tls(&out.bytes), Some(&host[..]), "{ctx}");
    }
    let mut no_sni = base[..spans[sni_index].1 + 6].to_vec();
    let len = no_sni.len();
    assert_eq!(change_tls_sni_seeded_like_c(&no_sni, &host, len, 3).rc, -1);
    no_sni.truncate(spans[sni_index].1);
    assert_eq!(change_tls_sni_seeded_like_c(&no_sni, &host, len, 3).bytes, no_sni);
}

#[test]
fn change_tls_sni_rejects_a_following_record_without_losing_bytes() {
    let mut input = include_bytes!("../../tests/fixtures/curl_tls13_example_com.bin").to_vec();
    input.extend_from_slice(&[0x17, 0x03, 0x03, 0x00, 0x03, 1, 2, 3]);
    let mutation = change_tls_sni_seeded_like_c(&input, b"example.com", input.len(), 7);
    assert_eq!(mutation.rc, -1);
    assert_eq!(mutation.bytes, input);
}

#[test]
fn change_tls_sni_rejects_handshake_record_after_fragmented_hello() {
    let input = include_bytes!("../../tests/fixtures/curl_tls13_example_com.bin");
    for split_at in [1, 2, 3, 4, 40] {
        let mut fragmented = input[..5].to_vec();
        fragmented[3..5].copy_from_slice(&(split_at as u16).to_be_bytes());
        fragmented.extend_from_slice(&input[5..5 + split_at]);
        fragmented.extend_from_slice(&input[..3]);
        fragmented.extend_from_slice(&((input.len() - 5 - split_at) as u16).to_be_bytes());
        fragmented.extend_from_slice(&input[5 + split_at..]);
        fragmented.extend_from_slice(&[0x16, 0x03, 0x01, 0x00, 0x04, 0x0b, 0, 0, 0]);
        let mutation = change_tls_sni_seeded_like_c(&fragmented, b"example.com", fragmented.len(), 7);
        assert_eq!(mutation.rc, -1, "split at {split_at}");
        assert_eq!(mutation.bytes, fragmented, "split at {split_at}");
    }
}

#[test]
fn change_tls_sni_keeps_pre_shared_key_last() {
    let mut input = include_bytes!("../../tests/fixtures/curl_tls13_example_com.bin").to_vec();
    let ext_offset = tls_marker_info(&input).expect("fixture SNI").ext_len_start;
    // One PSK identity and a 32-byte binder. The binder need not be valid for this structure test.
    let mut psk = vec![0, 9, 0, 3, b'a', b'b', b'c', 0, 0, 0, 0, 0, 33, 32];
    psk.extend_from_slice(&[7; 32]);
    input.extend_from_slice(&[0, 41, 0, psk.len() as u8]);
    input.extend_from_slice(&psk);
    let added = (psk.len() + 4) as u16;
    for offset in [3, ext_offset] {
        let value = u16::from_be_bytes([input[offset], input[offset + 1]]) + added;
        input[offset..offset + 2].copy_from_slice(&value.to_be_bytes());
    }
    let handshake_len = ((input[6] as usize) << 16) | ((input[7] as usize) << 8) | input[8] as usize;
    let handshake_len = handshake_len + usize::from(added);
    input[6] = (handshake_len >> 16) as u8;
    input[7] = (handshake_len >> 8) as u8;
    input[8] = handshake_len as u8;

    let psk_ext = input[input.len() - usize::from(added)..].to_vec();

    // A shorter host leaves spare bytes that become padding; pre_shared_key must stay last.
    let mutation = change_tls_sni_seeded_like_c(&input, b"a.io", input.len() + 16, 7);
    assert_eq!(mutation.rc, 0);
    assert!(mutation.bytes.ends_with(&psk_ext), "pre_shared_key is not the final extension");
    assert_eq!(extract_sni_via_tls_parser(&mutation.bytes).as_deref(), Some(&b"a.io"[..]));
}

#[test]
fn change_tls_sni_capacity_too_small_fails() {
    let mutation = change_tls_sni_seeded_like_c(DEFAULT_FAKE_TLS, b"x.co", DEFAULT_FAKE_TLS.len() - 1, 1);
    assert_eq!(mutation.rc, -1);
}

#[test]
fn change_tls_sni_same_length_host() {
    use crate::fake_profiles::{TlsFakeProfile, tls_fake_profile_bytes};
    // Use a well-formed single-record profile to avoid multi-record edge cases
    let input = tls_fake_profile_bytes(TlsFakeProfile::GoogleChrome);
    let original_sni = parse_tls(input).unwrap();
    let new_host = vec![b'a'; original_sni.len()];
    let capacity = input.len() + 100;
    let mutation = change_tls_sni_seeded_like_c(input, &new_host, capacity, 7);
    assert_eq!(mutation.rc, 0);
    let new_sni = parse_tls(&mutation.bytes);
    assert!(new_sni.is_some());
    assert_eq!(new_sni.unwrap().len(), original_sni.len());
}

#[test]
fn remove_tls_key_share_group_strips_x25519_but_keeps_supported_groups() {
    use crate::fake_profiles::{TlsFakeProfile, tls_fake_profile_bytes};

    let input = tls_fake_profile_bytes(TlsFakeProfile::GoogleChrome);
    let before = parse_tls_client_hello_layout(input).expect("google chrome layout");
    let mutation = remove_tls_key_share_group_like_c(input, 0x001d);
    assert_eq!(mutation.rc, 0);
    assert_eq!(parse_tls(&mutation.bytes), parse_tls(input));

    let after = parse_tls_client_hello_layout(&mutation.bytes).expect("mutated layout");
    let before_key_share = before.extensions.iter().find(|ext| ext.ext_type == 0x0033).expect("key_share");
    let after_key_share = after.extensions.iter().find(|ext| ext.ext_type == 0x0033).expect("key_share");
    let after_supported_groups = after.extensions.iter().find(|ext| ext.ext_type == 0x000a).expect("supported_groups");

    assert!(before_key_share.data_len > after_key_share.data_len);
    let key_share_bytes =
        &mutation.bytes[after_key_share.data_offset..after_key_share.data_offset + after_key_share.data_len];
    assert_eq!(u16::from_be_bytes([key_share_bytes[2], key_share_bytes[3]]), 0x0017);
    assert!(!key_share_bytes.windows(2).any(|window| window == [0x00, 0x1d]));

    let groups_bytes = &mutation.bytes
        [after_supported_groups.data_offset..after_supported_groups.data_offset + after_supported_groups.data_len];
    assert!(groups_bytes.windows(2).any(|window| window == [0x00, 0x1d]));
}

#[test]
fn remove_tls_key_share_group_fails_when_no_fallback_share_exists() {
    use crate::fake_profiles::{TlsFakeProfile, tls_fake_profile_bytes};

    let input = tls_fake_profile_bytes(TlsFakeProfile::IanaFirefox);
    let mutation = remove_tls_key_share_group_like_c(input, 0x001d);
    assert_eq!(mutation.rc, -1);
    assert_eq!(mutation.bytes, input);
}

// ── part_tls_like_c ───────────────────────────────────────────────

#[test]
fn part_tls_splits_record_at_midpoint() {
    let mutation = part_tls_like_c(DEFAULT_FAKE_TLS, 100);
    assert_eq!(mutation.rc, 5);
    // The output should be larger (second record header added)
    assert!(mutation.bytes.len() > DEFAULT_FAKE_TLS.len());
    // First record should start with 0x16
    assert_eq!(mutation.bytes[0], 0x16);
    // There should be a second record header somewhere
    // The first record's declared length should be ~100 bytes
    let first_record_len = u16::from_be_bytes([mutation.bytes[3], mutation.bytes[4]]) as usize;
    assert!(first_record_len <= 100);
}

#[test]
fn client_hello_fragmented_across_records_never_yields_a_wrong_host() {
    let input = crate::fake_profiles::tls_fake_profile_bytes(crate::fake_profiles::TlsFakeProfile::VkChrome);
    let host = &b"vk.com"[..];
    assert_eq!(parse_tls(input), Some(host));
    for pos in [20, 100, 150, 160, 170, 300] {
        let split = part_tls_like_c(input, pos);
        assert_eq!(split.rc, 5, "split at {pos}");
        let bytes = &split.bytes;
        assert!(matches!(parse_tls(bytes), None | Some(b"vk.com")), "split at {pos}: {:?}", parse_tls(bytes));
        if let Some(markers) = tls_marker_info(bytes) {
            assert_eq!(&bytes[markers.host_start..markers.host_end], host, "split at {pos}");
        }
        if let Some(layout) = parse_tls_client_hello_layout(bytes) {
            assert_eq!(&bytes[layout.markers.host_start..layout.markers.host_end], host, "split at {pos}");
        }
    }
}

#[test]
fn part_tls_at_zero_returns_split() {
    let mutation = part_tls_like_c(DEFAULT_FAKE_TLS, 0);
    // Position 0 means split at the very beginning
    assert_eq!(mutation.rc, 5);
}

#[test]
fn part_tls_beyond_record_returns_original() {
    let mutation = part_tls_like_c(DEFAULT_FAKE_TLS, DEFAULT_FAKE_TLS.len() as isize + 100);
    // Position beyond the record -- should return original unchanged
    assert_eq!(mutation.bytes.len(), DEFAULT_FAKE_TLS.len());
}

// ── tune_tls_padding_size_like_c on well-formed profiles ──────────

#[test]
fn tune_tls_padding_on_well_formed_profile() {
    use crate::fake_profiles::{TlsFakeProfile, tls_fake_profile_bytes};
    let input = tls_fake_profile_bytes(TlsFakeProfile::IanaFirefox);
    let grown = tune_tls_padding_size_like_c(input, input.len() + 20);
    assert_eq!(grown.rc, 0);
    assert_eq!(grown.bytes.len(), input.len() + 20);
    assert_eq!(parse_tls(&grown.bytes), parse_tls(input));
}

// ── padencap_tls_like_c on well-formed profiles ───────────────────

#[test]
fn padencap_on_well_formed_profile() {
    use crate::fake_profiles::{TlsFakeProfile, tls_fake_profile_bytes};
    let input = tls_fake_profile_bytes(TlsFakeProfile::GoogleChrome);
    let mutation = padencap_tls_like_c(input, 32);
    assert_eq!(mutation.rc, 0);
    // SNI should still be extractable
    assert_eq!(parse_tls(&mutation.bytes), parse_tls(input));
}

proptest::proptest! {
    #[test]
    fn structurally_valid_client_hello_cross_validation(data in arb_client_hello()) {
        // 1. Must be recognized as a ClientHello
        proptest::prop_assert!(is_tls_client_hello(&data));

        // 2. Manual parser must extract SNI
        let manual_sni = parse_tls(&data);
        proptest::prop_assert!(manual_sni.is_some(), "manual parser failed on valid ClientHello");

        // 3. tls-parser must also extract SNI (record is well-formed)
        let oracle_sni = extract_sni_via_tls_parser(&data);
        proptest::prop_assert!(oracle_sni.is_some(), "tls-parser failed on valid ClientHello");
        let oracle_bytes = oracle_sni.unwrap();

        // 4. Both must agree
        let manual_bytes = manual_sni.unwrap();
        proptest::prop_assert_eq!(manual_bytes, oracle_bytes.as_slice());

        // 5. TlsMarkerInfo structural invariants
        let info = tls_marker_info(&data).unwrap();
        proptest::prop_assert!(info.ext_len_start < info.sni_ext_start);
        proptest::prop_assert!(info.sni_ext_start < info.host_start);
        proptest::prop_assert!(info.host_start < info.host_end);
        proptest::prop_assert!(info.host_end <= data.len());
        proptest::prop_assert_eq!(&data[info.host_start..info.host_end], manual_bytes);
    }
}

// ── is_tls_server_hello ─────────────────────────────────────────

#[test]
fn is_tls_server_hello_accepts_valid_server_hello() {
    // Minimal buffer: 0x16 0x03 (TLS handshake), then version byte, length, then 0x02 (ServerHello type)
    let buf = [0x16, 0x03, 0x03, 0x00, 0x05, 0x02, 0x00, 0x00, 0x00, 0x00];
    assert!(is_tls_server_hello(&buf));
}

#[test]
fn is_tls_server_hello_rejects_client_hello() {
    assert!(!is_tls_server_hello(DEFAULT_FAKE_TLS));
}

#[test]
fn is_tls_server_hello_rejects_short_input() {
    assert!(!is_tls_server_hello(&[0x16, 0x03, 0x03, 0x00, 0x05]));
    assert!(!is_tls_server_hello(&[0x16, 0x03]));
    assert!(!is_tls_server_hello(&[]));
}

#[test]
fn is_tls_server_hello_rejects_non_handshake_content_type() {
    let buf = [0x17, 0x03, 0x03, 0x00, 0x05, 0x02, 0x00, 0x00, 0x00, 0x00];
    assert!(!is_tls_server_hello(&buf));
}

// ── tls_session_id_mismatch ─────────────────────────────────────

/// Build a minimal ServerHello response buffer.
///
/// Layout (matching real ServerHello):
/// - Bytes 0-4: record header (0x16 0x03 0x03 + 2-byte length)
/// - Byte 5: 0x02 (ServerHello handshake type)
/// - Bytes 6-8: handshake length (3 bytes)
/// - Bytes 9-10: version (0x03 0x03)
/// - Bytes 11-42: random (32 bytes)
/// - Byte 43: session_id_length
/// - Bytes 44..44+sid_len: session_id
/// - 2 bytes: cipher suite
/// - 1 byte: compression method
/// - 2 bytes: extensions list length
/// - extensions data
fn build_server_hello_resp(sid: &[u8], include_supported_versions: bool) -> Vec<u8> {
    let mut buf = Vec::with_capacity(128);
    // Record header
    buf.extend_from_slice(&[0x16, 0x03, 0x03, 0x00, 0x00]); // placeholder length
    // Handshake header: ServerHello (0x02)
    buf.push(0x02);
    buf.extend_from_slice(&[0x00, 0x00, 0x00]); // placeholder hs length
    // Version
    buf.extend_from_slice(&[0x03, 0x03]);
    // Random (32 bytes)
    buf.extend_from_slice(&[0xBB; 32]);
    // Session ID
    buf.push(sid.len() as u8);
    buf.extend_from_slice(sid);
    // Cipher suite (2 bytes)
    buf.extend_from_slice(&[0x13, 0x01]); // TLS_AES_128_GCM_SHA256
    // Compression method (1 byte)
    buf.push(0x00);
    // Extensions
    if include_supported_versions {
        let ext_data: &[u8] = &[0x00, 0x2b, 0x00, 0x02, 0x03, 0x04]; // supported_versions ext
        let ext_list_len = ext_data.len() as u16;
        buf.extend_from_slice(&ext_list_len.to_be_bytes());
        buf.extend_from_slice(ext_data);
    } else {
        buf.extend_from_slice(&[0x00, 0x00]); // empty extensions
    }
    // Patch lengths
    let hs_len = (buf.len() - 9) as u32;
    buf[6] = (hs_len >> 16) as u8;
    buf[7] = (hs_len >> 8) as u8;
    buf[8] = hs_len as u8;
    let record_len = (buf.len() - 5) as u16;
    buf[3..5].copy_from_slice(&record_len.to_be_bytes());
    // Ensure minimum length of 75
    if buf.len() < 75 {
        buf.resize(75, 0);
    }
    buf
}

#[test]
fn tls_session_id_mismatch_returns_false_for_short_inputs() {
    assert!(!tls_session_id_mismatch(&[0; 74], &[0; 74]));
    assert!(!tls_session_id_mismatch(&[], &[]));
}

#[test]
fn tls_session_id_mismatch_returns_false_for_non_client_hello_req() {
    let non_ch = vec![0; 80];
    let resp = build_server_hello_resp(&[0; 32], true);
    assert!(!tls_session_id_mismatch(&non_ch, &resp));
}

#[test]
fn tls_session_id_mismatch_returns_false_without_supported_versions() {
    let sid_len = DEFAULT_FAKE_TLS[43] as usize;
    let sid = &DEFAULT_FAKE_TLS[44..44 + sid_len];
    let resp = build_server_hello_resp(sid, false);
    assert!(!tls_session_id_mismatch(DEFAULT_FAKE_TLS, &resp));
}

#[test]
fn tls_session_id_mismatch_detects_different_sid_lengths() {
    // A well-formed ServerHello that echoes one byte less than the request sent.
    let req_sid_len = DEFAULT_FAKE_TLS[43] as usize;
    let resp = build_server_hello_resp(&vec![0xAA; req_sid_len - 1], true);
    assert_eq!(resp[43] as usize, req_sid_len - 1);
    assert!(tls_session_id_mismatch(DEFAULT_FAKE_TLS, &resp));
}

#[test]
fn tls_session_id_mismatch_detects_different_sid_content() {
    let sid_len = DEFAULT_FAKE_TLS[43] as usize;
    if sid_len == 0 {
        return; // Can't test content mismatch with zero-length SID
    }
    let mut sid = DEFAULT_FAKE_TLS[44..44 + sid_len].to_vec();
    sid[0] ^= 0xFF; // Flip bits in first byte
    let resp = build_server_hello_resp(&sid, true);
    assert!(tls_session_id_mismatch(DEFAULT_FAKE_TLS, &resp));
}

#[test]
fn tls_session_id_mismatch_returns_false_for_matching_sids() {
    let sid_len = DEFAULT_FAKE_TLS[43] as usize;
    let sid = &DEFAULT_FAKE_TLS[44..44 + sid_len];
    let resp = build_server_hello_resp(sid, true);
    assert!(!tls_session_id_mismatch(DEFAULT_FAKE_TLS, &resp));
}

// ── merge_tls_records ───────────────────────────────────────────

#[test]
fn merge_tls_records_single_record_removes_nothing() {
    let mut buf = DEFAULT_FAKE_TLS.to_vec();
    let n = buf.len();
    let removed = merge_tls_records(&mut buf, n);
    assert_eq!(removed, 0);
}

#[test]
fn merge_tls_records_short_input_returns_zero() {
    let mut buf = [0u8; 4];
    let n = buf.len();
    assert_eq!(merge_tls_records(&mut buf, n), 0);
    assert_eq!(merge_tls_records(&mut buf, 0), 0);
}

#[test]
fn merge_tls_records_invalid_length_returns_zero() {
    // Buffer where read_u16 at offset 3 would fail (too short)
    let mut buf = [0x16, 0x03, 0x01, 0x00];
    let n = buf.len();
    assert_eq!(merge_tls_records(&mut buf, n), 0);
}

// ── find_tls_ext_offset and adjust_tls_lengths ──────────────────

#[test]
fn find_tls_ext_offset_locates_sni_in_default_fake() {
    let markers = tls_marker_info(DEFAULT_FAKE_TLS).unwrap();
    let found = find_tls_ext_offset(0x0000, DEFAULT_FAKE_TLS, markers.ext_len_start);
    assert!(found.is_some(), "should find SNI extension");
}

#[test]
fn find_tls_ext_offset_returns_none_for_absent_type() {
    let markers = tls_marker_info(DEFAULT_FAKE_TLS).unwrap();
    let found = find_tls_ext_offset(0xDEAD, DEFAULT_FAKE_TLS, markers.ext_len_start);
    assert!(found.is_none());
}

#[test]
fn find_tls_ext_offset_returns_none_for_short_data() {
    assert!(find_tls_ext_offset(0x0000, &[0x00], 0).is_none());
    assert!(find_tls_ext_offset(0x0000, &[], 0).is_none());
}

#[test]
fn adjust_tls_lengths_positive_delta_updates_all_fields() {
    let mut buf = DEFAULT_FAKE_TLS.to_vec();
    let markers = tls_marker_info(&buf).unwrap();
    let orig_record = read_u16(&buf, 3).unwrap();
    let orig_hs = read_u24(&buf, 6).unwrap();
    let orig_ext = read_u16(&buf, markers.ext_len_start).unwrap();

    assert!(adjust_tls_lengths(&mut buf, markers.ext_len_start, 10));

    assert_eq!(read_u16(&buf, 3).unwrap(), orig_record + 10);
    assert_eq!(read_u24(&buf, 6).unwrap(), orig_hs + 10);
    assert_eq!(read_u16(&buf, markers.ext_len_start).unwrap(), orig_ext + 10);
}

#[test]
fn adjust_tls_lengths_negative_delta_updates_all_fields() {
    let mut buf = DEFAULT_FAKE_TLS.to_vec();
    let markers = tls_marker_info(&buf).unwrap();
    let orig_record = read_u16(&buf, 3).unwrap();

    assert!(adjust_tls_lengths(&mut buf, markers.ext_len_start, -5));
    assert_eq!(read_u16(&buf, 3).unwrap(), orig_record - 5);
}

#[test]
fn adjust_tls_lengths_rejects_overflow_negative() {
    let mut buf = DEFAULT_FAKE_TLS.to_vec();
    let markers = tls_marker_info(&buf).unwrap();
    assert!(!adjust_tls_lengths(&mut buf, markers.ext_len_start, -100_000));
}

#[test]
fn adjust_tls_lengths_rejects_short_buffer() {
    let mut buf = [0u8; 4];
    assert!(!adjust_tls_lengths(&mut buf, 2, 1));
}

// ── parse_tls_client_hello_handshake_layout markers ─────────────

#[test]
fn marker_info_in_handshake_parses_bare_handshake() {
    // DEFAULT_FAKE_TLS has a 5-byte record header, strip it
    let handshake = &DEFAULT_FAKE_TLS[5..];
    let marker = parse_tls_client_hello_handshake_layout(handshake).map(|layout| layout.markers);
    assert!(marker.is_some(), "should parse bare handshake");

    // Compare with record-based parse (offsets should differ by 5)
    let record_marker = tls_marker_info(DEFAULT_FAKE_TLS).unwrap();
    let hs_marker = marker.unwrap();
    assert_eq!(record_marker.ext_len_start, hs_marker.ext_len_start + 5);
    assert_eq!(record_marker.host_start, hs_marker.host_start + 5);
    assert_eq!(record_marker.host_end, hs_marker.host_end + 5);
}

// ── build_ext_test_buffer helper ─────────────────────────────────

/// Build a minimal buffer that simulates a TLS record with an extension list.
/// Layout: [record header 5B][handshake header 4B][35B filler][ext_list_len 2B][extensions...]
fn build_ext_test_buffer(extensions: &[(u16, &[u8])]) -> (Vec<u8>, usize) {
    let ext_data_len: usize = extensions.iter().map(|(_, data)| 4 + data.len()).sum();
    let handshake_len = 35 + 2 + ext_data_len;
    let record_len = handshake_len + 4;
    let mut buf = Vec::with_capacity(5 + record_len + 64); // extra capacity for resize tests
    // Record header: 0x16 0x03 0x03 [len]
    buf.push(0x16);
    buf.extend_from_slice(&0x0303u16.to_be_bytes());
    buf.extend_from_slice(&(record_len as u16).to_be_bytes());
    // Handshake header: 0x01 [3-byte len]
    buf.push(0x01);
    buf.push(0x00);
    buf.extend_from_slice(&(handshake_len as u16).to_be_bytes());
    // 35 bytes of ClientHello filler (version + random + session_id_len)
    buf.extend_from_slice(&[0u8; 35]);
    let ext_list_offset = buf.len();
    // Extension list length
    buf.extend_from_slice(&(ext_data_len as u16).to_be_bytes());
    for (kind, data) in extensions {
        buf.extend_from_slice(&kind.to_be_bytes());
        buf.extend_from_slice(&(data.len() as u16).to_be_bytes());
        buf.extend_from_slice(data);
    }
    (buf, ext_list_offset)
}

// ── remove_tls_ext tests ─────────────────────────────────────────

#[test]
fn remove_tls_ext_removes_known_extension() {
    let (mut buf, skip) = build_ext_test_buffer(&[(0x0000, b"sni-data"), (0x0010, b"alpn-data")]);
    let n = buf.len();
    let removed = remove_tls_ext(&mut buf, n, skip, 0x0010);
    assert_eq!(removed, 4 + 9); // 4-byte header + "alpn-data".len()
}

#[test]
fn remove_tls_ext_returns_zero_for_absent_extension() {
    let (mut buf, skip) = build_ext_test_buffer(&[(0x0000, b"sni")]);
    let n = buf.len();
    assert_eq!(remove_tls_ext(&mut buf, n, skip, 0xffff), 0);
}

#[test]
fn remove_tls_ext_preserves_remaining_data() {
    let (mut buf, skip) = build_ext_test_buffer(&[(0x0000, b"sni"), (0x0010, b"alpn"), (0x002b, b"sv")]);
    let n = buf.len();
    let removed = remove_tls_ext(&mut buf, n, skip, 0x0010);
    assert!(removed > 0);
    // After removal, supported_versions (0x002b) should still be findable
    let new_n = n - removed;
    assert!(find_tls_ext_offset(0x002b, &buf[..new_n], skip).is_some());
}

// ── remove_ks_group tests ────────────────────────────────────────

#[test]
fn remove_ks_group_removes_matching_group() {
    let group_x25519: u16 = 0x001d;
    let group_kyber: u16 = 0x11ec;
    let key_x25519 = [0xAA; 32];
    let key_kyber = [0xBB; 64];
    let mut ks_data = Vec::new();
    let groups_len = (2 + 2 + key_x25519.len()) + (2 + 2 + key_kyber.len());
    ks_data.extend_from_slice(&(groups_len as u16).to_be_bytes());
    ks_data.extend_from_slice(&group_x25519.to_be_bytes());
    ks_data.extend_from_slice(&(key_x25519.len() as u16).to_be_bytes());
    ks_data.extend_from_slice(&key_x25519);
    ks_data.extend_from_slice(&group_kyber.to_be_bytes());
    ks_data.extend_from_slice(&(key_kyber.len() as u16).to_be_bytes());
    ks_data.extend_from_slice(&key_kyber);
    let (mut buf, skip) = build_ext_test_buffer(&[(0x0033, &ks_data)]);
    let n = buf.len();
    let removed = remove_ks_group(&mut buf, n, skip, group_kyber);
    assert_eq!(removed, 4 + key_kyber.len()); // 4-byte group header + 64-byte key
}

#[test]
fn remove_ks_group_returns_zero_for_absent_group() {
    let key = [0xAA; 32];
    let mut ks_data = Vec::new();
    ks_data.extend_from_slice(&36u16.to_be_bytes()); // groups_list_len
    ks_data.extend_from_slice(&0x001du16.to_be_bytes()); // x25519
    ks_data.extend_from_slice(&(key.len() as u16).to_be_bytes());
    ks_data.extend_from_slice(&key);
    let (mut buf, skip) = build_ext_test_buffer(&[(0x0033, &ks_data)]);
    let n = buf.len();
    assert_eq!(remove_ks_group(&mut buf, n, skip, 0x11ec), 0);
}

#[test]
fn remove_ks_group_returns_zero_without_key_share_ext() {
    let (mut buf, skip) = build_ext_test_buffer(&[(0x0000, b"sni")]);
    let n = buf.len();
    assert_eq!(remove_ks_group(&mut buf, n, skip, 0x001d), 0);
}

// ── resize_sni tests ─────────────────────────────────────────────

#[test]
fn resize_sni_grows_extension() {
    let sni_name = b"ab";
    let mut sni_ext_data = Vec::new();
    sni_ext_data.extend_from_slice(&((sni_name.len() + 3) as u16).to_be_bytes());
    sni_ext_data.push(0x00);
    sni_ext_data.extend_from_slice(&(sni_name.len() as u16).to_be_bytes());
    sni_ext_data.extend_from_slice(sni_name);
    let sni_size = sni_ext_data.len();
    let (mut buf, skip) = build_ext_test_buffer(&[(0x0000, &sni_ext_data)]);
    buf.extend_from_slice(&[0u8; 64]); // extra capacity for growth
    let n = buf.len() - 64;
    let sni_offs = find_tls_ext_offset(0x0000, &buf[..n], skip).unwrap();
    assert!(resize_sni(&mut buf, n, sni_offs, sni_size, 10));
}

#[test]
fn resize_sni_shrinks_extension() {
    let sni_name = b"longexample.com";
    let mut sni_ext_data = Vec::new();
    sni_ext_data.extend_from_slice(&((sni_name.len() + 3) as u16).to_be_bytes());
    sni_ext_data.push(0x00);
    sni_ext_data.extend_from_slice(&(sni_name.len() as u16).to_be_bytes());
    sni_ext_data.extend_from_slice(sni_name);
    let sni_size = sni_ext_data.len();
    let (mut buf, skip) = build_ext_test_buffer(&[(0x0000, &sni_ext_data)]);
    let n = buf.len();
    let sni_offs = find_tls_ext_offset(0x0000, &buf[..n], skip).unwrap();
    assert!(resize_sni(&mut buf, n, sni_offs, sni_size, 3));
}

#[test]
fn resize_sni_rejects_overflow() {
    let sni_name = b"a";
    let mut sni_ext_data = Vec::new();
    sni_ext_data.extend_from_slice(&((sni_name.len() + 3) as u16).to_be_bytes());
    sni_ext_data.push(0x00);
    sni_ext_data.extend_from_slice(&(sni_name.len() as u16).to_be_bytes());
    sni_ext_data.extend_from_slice(sni_name);
    let sni_size = sni_ext_data.len();
    let (mut buf, skip) = build_ext_test_buffer(&[(0x0000, &sni_ext_data)]);
    let n = buf.len();
    let sni_offs = find_tls_ext_offset(0x0000, &buf[..n], skip).unwrap();
    assert!(!resize_sni(&mut buf, n, sni_offs, sni_size, 50000));
}

// ── resize_ech_ext tests ─────────────────────────────────────────

#[test]
fn resize_ech_ext_returns_zero_when_absent() {
    let (mut buf, skip) = build_ext_test_buffer(&[(0x0000, b"sni")]);
    let n = buf.len();
    assert_eq!(resize_ech_ext(&mut buf, n, skip, 10), 0);
}

#[test]
fn randomize_tls_client_hello_applies_sni_then_fields_then_session_id() {
    let original = randomize_tls_seeded_like_c(DEFAULT_FAKE_TLS, 9).bytes;
    let mut expected = randomize_tls_sni_seeded_like_c(DEFAULT_FAKE_TLS, 42).bytes;
    expected = randomize_tls_seeded_like_c(&expected, 42).bytes;
    let sid_len = expected[43] as usize;
    expected[44..44 + sid_len].copy_from_slice(&original[44..44 + sid_len]);

    let mut buf = DEFAULT_FAKE_TLS.to_vec();
    let steps = crate::TlsRandomization { sni: true, fields: true, session_id_from: Some(&original) };
    assert!(crate::randomize_tls_client_hello(&mut buf, 42, steps));
    assert_eq!(buf, expected);
}

#[test]
fn randomize_tls_client_hello_reports_missing_sni() {
    let mut buf = vec![0x16, 0x03, 0x01];
    let steps = crate::TlsRandomization { sni: true, ..Default::default() };
    assert!(!crate::randomize_tls_client_hello(&mut buf, 1, steps));
    assert_eq!(buf, [0x16, 0x03, 0x01]);
}
