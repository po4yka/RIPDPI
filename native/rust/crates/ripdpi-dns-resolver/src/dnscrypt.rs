mod certificate;
mod cipher;
mod framing;
mod identity;
mod padding;

pub(crate) use certificate::{parse_dnscrypt_certificate, select_dnscrypt_certificate};
pub(crate) use cipher::DnsCryptCipher;
pub(crate) use framing::{DNSCRYPT_RESPONSE_AUTH_FAILED, decrypt_dnscrypt_response};
pub(crate) use identity::{dnscrypt_provider_name, dnscrypt_verifying_key};
pub(crate) use padding::{DNSCRYPT_MAX_PADDED_QUERY, dnscrypt_pad, dnscrypt_unpad};

pub(crate) const DNSCRYPT_CERT_MAGIC: [u8; 4] = *b"DNSC";
/// `es_version` for the classic NaCl box (XSalsa20Poly1305), RFC 8937 / DNSCrypt v2.
pub(crate) const DNSCRYPT_ES_VERSION_XSALSA: u16 = 1;
/// `es_version` for XChaCha20Poly1305, the default DNSCrypt v2 suite.
pub(crate) const DNSCRYPT_ES_VERSION_XCHACHA: u16 = 2;
pub(crate) const DNSCRYPT_RESPONSE_MAGIC: [u8; 8] = [0x72, 0x36, 0x66, 0x6e, 0x76, 0x57, 0x6a, 0x38];
pub(crate) const DNSCRYPT_NONCE_SIZE: usize = 24;
pub(crate) const DNSCRYPT_QUERY_NONCE_HALF: usize = DNSCRYPT_NONCE_SIZE / 2;
pub(crate) const DNSCRYPT_CERT_SIZE: usize = 124;
pub(crate) const DNSCRYPT_PADDING_BLOCK_SIZE: usize = 64;

#[cfg(test)]
mod tests {
    use super::*;
    use crate::types::EncryptedDnsError;
    use crate::types::{EncryptedDnsEndpoint, EncryptedDnsProtocol};
    use ring::signature::{Ed25519KeyPair, KeyPair};

    /// Build a valid Ed25519-signed DNSCrypt certificate for testing.
    ///
    /// The ed25519 signature covers `bytes[72..]` only, so the es_version field at
    /// `bytes[4..6]` can be overwritten without invalidating the signature.
    fn test_keypair_and_cert_with_es_version(es_version: u16) -> ([u8; 32], Vec<u8>) {
        signed_cert(es_version, 1, 1_700_000_000, 1_700_086_400, &[])
    }

    /// A certificate signed by the fixed test provider key, with `extensions`
    /// appended after the fixed fields and covered by the signature.
    fn signed_cert(
        es_version: u16,
        serial: u32,
        valid_from: u32,
        valid_until: u32,
        extensions: &[u8],
    ) -> ([u8; 32], Vec<u8>) {
        signed_cert_with_resolver_key(es_version, serial, valid_from, valid_until, extensions, [9u8; 32])
    }

    /// Like `signed_cert`, with the resolver public key chosen by the caller.
    fn signed_cert_with_resolver_key(
        es_version: u16,
        serial: u32,
        valid_from: u32,
        valid_until: u32,
        extensions: &[u8],
        resolver_public_key: [u8; 32],
    ) -> ([u8; 32], Vec<u8>) {
        let key_pair = Ed25519KeyPair::from_seed_unchecked(&[7u8; 32]).expect("ed25519 keypair");
        let public_bytes: [u8; 32] = key_pair.public_key().as_ref().try_into().unwrap();

        let mut client_magic = [0u8; 8];
        client_magic.copy_from_slice(&resolver_public_key[..8]);

        let mut inner = Vec::with_capacity(52 + extensions.len());
        inner.extend_from_slice(&resolver_public_key);
        inner.extend_from_slice(&client_magic);
        inner.extend_from_slice(&serial.to_be_bytes());
        inner.extend_from_slice(&valid_from.to_be_bytes());
        inner.extend_from_slice(&valid_until.to_be_bytes());
        inner.extend_from_slice(extensions);
        let signature = key_pair.sign(&inner);

        let mut cert = Vec::with_capacity(DNSCRYPT_CERT_SIZE + extensions.len());
        cert.extend_from_slice(&DNSCRYPT_CERT_MAGIC);
        cert.extend_from_slice(&es_version.to_be_bytes());
        cert.extend_from_slice(&0u16.to_be_bytes());
        cert.extend_from_slice(signature.as_ref());
        cert.extend_from_slice(&inner);
        assert_eq!(cert.len(), DNSCRYPT_CERT_SIZE + extensions.len());

        (public_bytes, cert)
    }

    fn test_keypair_and_cert() -> ([u8; 32], Vec<u8>) {
        test_keypair_and_cert_with_es_version(DNSCRYPT_ES_VERSION_XCHACHA)
    }

    fn make_endpoint(public_key: Option<&str>) -> EncryptedDnsEndpoint {
        EncryptedDnsEndpoint {
            protocol: EncryptedDnsProtocol::DnsCrypt,
            resolver_id: None,
            host: "test".into(),
            port: 443,
            tls_server_name: None,
            bootstrap_ips: vec![],
            doh_url: None,
            dnscrypt_provider_name: Some("test".into()),
            dnscrypt_public_key: public_key.map(String::from),
            odoh: None,
        }
    }

    // -- parse_dnscrypt_certificate tests --

    #[test]
    fn parse_certificate_accepts_valid_signature() {
        let (pk, cert) = test_keypair_and_cert();
        let parsed = parse_dnscrypt_certificate(&cert, &pk, "test.provider").expect("valid cert");
        assert_eq!(parsed.valid_from, 1_700_000_000);
        assert_eq!(parsed.valid_until, 1_700_086_400);
    }

    #[test]
    fn parse_certificate_extracts_resolver_key_and_client_magic() {
        let (pk, cert) = test_keypair_and_cert();
        let parsed = parse_dnscrypt_certificate(&cert, &pk, "test.provider").expect("valid cert");
        assert_eq!(&parsed.resolver_public_key, &cert[72..104]);
        assert_eq!(&parsed.client_magic, &cert[104..112]);
    }

    #[test]
    fn parse_certificate_rejects_tampered_signature() {
        let (pk, mut cert) = test_keypair_and_cert();
        cert[10] ^= 0xff;
        let err = parse_dnscrypt_certificate(&cert, &pk, "test.provider").unwrap_err();
        assert!(matches!(err, EncryptedDnsError::DnsCryptVerification(_)));
    }

    #[test]
    fn parse_certificate_rejects_wrong_verifying_key() {
        let (_pk, cert) = test_keypair_and_cert();
        let wrong_key = [0xAA; 32];
        let err = parse_dnscrypt_certificate(&cert, &wrong_key, "test.provider").unwrap_err();
        assert!(matches!(err, EncryptedDnsError::DnsCryptVerification(_)));
    }

    #[test]
    fn parse_certificate_rejects_wrong_size() {
        let (pk, cert) = test_keypair_and_cert();
        let err = parse_dnscrypt_certificate(&cert[..100], &pk, "test.provider").unwrap_err();
        assert!(matches!(err, EncryptedDnsError::DnsCryptCertificate(_)));
    }

    #[test]
    fn parse_certificate_rejects_bad_magic() {
        let (pk, mut cert) = test_keypair_and_cert();
        cert[0..4].copy_from_slice(b"NOPE");
        let err = parse_dnscrypt_certificate(&cert, &pk, "test.provider").unwrap_err();
        assert!(matches!(err, EncryptedDnsError::DnsCryptCertificate(_)));
    }

    #[test]
    fn parse_certificate_rejects_unsupported_es_version() {
        let (pk, mut cert) = test_keypair_and_cert();
        cert[4..6].copy_from_slice(&3u16.to_be_bytes());
        let err = parse_dnscrypt_certificate(&cert, &pk, "test.provider").unwrap_err();
        assert!(matches!(err, EncryptedDnsError::DnsCryptCertificate(_)));
    }

    #[test]
    fn parse_certificate_accepts_xsalsa_es_version() {
        let (pk, cert) = test_keypair_and_cert_with_es_version(DNSCRYPT_ES_VERSION_XSALSA);
        let parsed = parse_dnscrypt_certificate(&cert, &pk, "test.provider").expect("valid xsalsa cert");
        assert_eq!(parsed.es_version, DNSCRYPT_ES_VERSION_XSALSA);

        // The stored es_version must route to the XSalsa cipher variant.
        use x25519_dalek::{PublicKey, StaticSecret};
        let sk = StaticSecret::from([1u8; 32]);
        let resolver_pk = PublicKey::from(parsed.resolver_public_key);
        let cipher = DnsCryptCipher::new(parsed.es_version, &resolver_pk, &sk).expect("xsalsa cipher");
        assert!(matches!(cipher, DnsCryptCipher::XSalsa(_)));
    }

    #[test]
    fn parse_certificate_accepts_xchacha_es_version() {
        let (pk, cert) = test_keypair_and_cert_with_es_version(DNSCRYPT_ES_VERSION_XCHACHA);
        let parsed = parse_dnscrypt_certificate(&cert, &pk, "test.provider").expect("valid xchacha cert");
        assert_eq!(parsed.es_version, DNSCRYPT_ES_VERSION_XCHACHA);
    }

    #[test]
    fn parse_certificate_accepts_signed_extensions() {
        let (pk, cert) = signed_cert(DNSCRYPT_ES_VERSION_XCHACHA, 1, 10, 20, &[0xee; 8]);
        let parsed = parse_dnscrypt_certificate(&cert, &pk, "test.provider").expect("extensions are ignored");
        assert_eq!((parsed.valid_from, parsed.valid_until), (10, 20));
    }

    #[test]
    fn parse_certificate_rejects_empty_validity_window() {
        let (pk, cert) = signed_cert(DNSCRYPT_ES_VERSION_XCHACHA, 1, 20, 20, &[]);
        let err = parse_dnscrypt_certificate(&cert, &pk, "test.provider").unwrap_err();
        assert!(matches!(err, EncryptedDnsError::DnsCryptCertificate(_)));
    }

    #[test]
    fn parse_certificate_rejects_small_order_resolver_keys() {
        let mut one = [0u8; 32];
        one[0] = 1;
        for resolver_key in [[0u8; 32], one] {
            let (pk, cert) = signed_cert_with_resolver_key(DNSCRYPT_ES_VERSION_XCHACHA, 1, 10, 20, &[], resolver_key);
            let err = parse_dnscrypt_certificate(&cert, &pk, "test.provider").unwrap_err();
            assert!(matches!(err, EncryptedDnsError::DnsCryptCertificate(_)), "{resolver_key:?}: {err:?}");
        }
    }

    #[test]
    fn select_certificate_skips_a_small_order_resolver_key() {
        let (pk, small_order) = signed_cert_with_resolver_key(DNSCRYPT_ES_VERSION_XCHACHA, 9, 10, 20, &[], [0u8; 32]);
        let (_, normal) = signed_cert(DNSCRYPT_ES_VERSION_XCHACHA, 4, 10, 20, &[]);

        let selected = select_dnscrypt_certificate([small_order.as_slice(), &normal], &pk, "test.provider", 15)
            .expect("the normal certificate is usable");

        assert_eq!(selected.serial, 4);
    }

    #[test]
    fn select_certificate_ignores_records_it_cannot_use() {
        let (pk, good) = signed_cert(DNSCRYPT_ES_VERSION_XCHACHA, 4, 10, 20, &[]);
        let (_, mut post_quantum) = signed_cert(DNSCRYPT_ES_VERSION_XCHACHA, 9, 10, 20, &[0; 1196]);
        post_quantum[4..6].copy_from_slice(&3u16.to_be_bytes());
        let mut bad_signature = good.clone();
        bad_signature[80] ^= 0xff;
        let records = [post_quantum.as_slice(), b"stray TXT string".as_slice(), bad_signature.as_slice(), &good];

        let selected = select_dnscrypt_certificate(records, &pk, "test.provider", 15).expect("one usable record");

        assert_eq!(selected.serial, 4);
    }

    #[test]
    fn select_certificate_prefers_xchacha_then_highest_serial() {
        let (pk, legacy) = signed_cert(DNSCRYPT_ES_VERSION_XSALSA, 1, 10, 1_000_000, &[]);
        let (_, older) = signed_cert(DNSCRYPT_ES_VERSION_XCHACHA, 7, 10, 100, &[]);
        let (_, newest) = signed_cert(DNSCRYPT_ES_VERSION_XCHACHA, 8, 10, 90, &[]);

        let selected =
            select_dnscrypt_certificate([legacy.as_slice(), &newest, &older], &pk, "test.provider", 50).expect("cert");

        assert_eq!((selected.es_version, selected.serial), (DNSCRYPT_ES_VERSION_XCHACHA, 8));
    }

    #[test]
    fn select_certificate_reports_the_last_rejection_when_nothing_is_usable() {
        let (pk, mut tampered) = signed_cert(DNSCRYPT_ES_VERSION_XCHACHA, 1, 10, 20, &[]);
        tampered[100] ^= 0xff;
        let err = select_dnscrypt_certificate([tampered.as_slice()], &pk, "test.provider", 15).unwrap_err();
        assert!(matches!(err, EncryptedDnsError::DnsCryptVerification(_)));
    }

    // -- dnscrypt_verifying_key tests --

    #[test]
    fn verifying_key_parses_valid_hex() {
        let endpoint = make_endpoint(Some("0102030405060708091011121314151617181920212223242526272829303132"));
        let key = dnscrypt_verifying_key(&endpoint).expect("valid key");
        assert_eq!(key[0], 0x01);
        assert_eq!(key[31], 0x32);
    }

    #[test]
    fn verifying_key_rejects_missing_public_key() {
        let endpoint = make_endpoint(None);
        assert!(dnscrypt_verifying_key(&endpoint).is_err());
    }

    #[test]
    fn verifying_key_rejects_invalid_hex() {
        let endpoint = make_endpoint(Some("not_hex"));
        assert!(dnscrypt_verifying_key(&endpoint).is_err());
    }

    // -- dnscrypt_pad / dnscrypt_unpad tests --

    #[test]
    fn pad_unpad_round_trips() {
        for size in [0, 1, 10, 63, 64, 65, 127, 128] {
            let payload: Vec<u8> = (0..size).map(|i: usize| (i % 255) as u8).collect();
            let padded = dnscrypt_pad(&payload).expect("pad");
            assert_eq!(padded.len() % DNSCRYPT_PADDING_BLOCK_SIZE, 0, "padded size for input len {size}");
            assert!(padded.len() > payload.len(), "room for marker at len {size}");
            let unpadded = dnscrypt_unpad(&padded).expect("unpad");
            assert_eq!(unpadded, payload, "round-trip at len {size}");
        }
    }

    #[test]
    fn pad_adds_one_to_256_bytes_in_whole_blocks_for_every_length() {
        for size in 0..=400usize {
            let payload = vec![0x41u8; size];
            let padded = dnscrypt_pad(&payload).expect("pad");
            let added = padded.len() - size;
            assert_eq!(padded.len() % 64, 0, "len {size}");
            assert!((1..=256).contains(&added), "len {size} added {added}");
            assert_eq!(dnscrypt_unpad(&padded).expect("unpad"), payload, "len {size}");
        }
    }

    #[test]
    fn pad_never_exceeds_the_largest_query_near_the_limit() {
        for size in 3700..3968usize {
            let padded = dnscrypt_pad(&vec![0x41u8; size]).expect("pad");
            let added = padded.len() - size;
            assert!(padded.len() <= 3968, "len {size} padded to {}", padded.len());
            assert_eq!(padded.len() % 64, 0, "len {size}");
            assert!((1..=256).contains(&added), "len {size} added {added}");
        }
    }

    #[test]
    fn pad_length_is_random_within_the_allowed_blocks() {
        let payload = vec![0x41u8; 33];
        let mut seen = std::collections::BTreeSet::new();
        for _ in 0..200 {
            seen.insert(dnscrypt_pad(&payload).expect("pad").len());
        }
        assert!(seen.len() >= 2, "padded length never varied: {seen:?}");
        assert!(seen.iter().all(|len| [64, 128, 192, 256].contains(len)), "{seen:?}");
    }

    #[test]
    fn pad_stops_at_the_largest_query_that_fits_in_4096_bytes() {
        assert_eq!(dnscrypt_pad(&vec![0x41u8; 3967]).expect("pad").len(), 3968);
        let err = dnscrypt_pad(&vec![0x41u8; 3968]).unwrap_err();
        assert!(matches!(err, EncryptedDnsError::DnsMessageTooLarge { .. }), "{err:?}");
    }

    #[test]
    fn unpad_accepts_any_valid_padding_length() {
        let mut short = vec![0x41u8; 10];
        short.push(0x80);
        short.extend_from_slice(&[0u8; 5]);
        assert_eq!(dnscrypt_unpad(&short).expect("unpad"), vec![0x41u8; 10]);

        let mut long = vec![0x41u8; 10];
        long.push(0x80);
        long.extend_from_slice(&[0u8; 300]);
        assert_eq!(dnscrypt_unpad(&long).expect("unpad"), vec![0x41u8; 10]);
    }

    #[test]
    fn unpad_rejects_all_zeros() {
        let bad = vec![0u8; 64];
        assert!(dnscrypt_unpad(&bad).is_err());
    }

    // ---- dnscrypt_provider_name tests ----

    #[test]
    fn provider_name_extracts_trimmed_name() {
        let mut ep = make_endpoint(None);
        ep.dnscrypt_provider_name = Some("  2.dnscrypt-cert.example.com  ".to_string());
        assert_eq!(dnscrypt_provider_name(&ep).unwrap(), "2.dnscrypt-cert.example.com");
    }

    #[test]
    fn provider_name_rejects_none() {
        let mut ep = make_endpoint(None);
        ep.dnscrypt_provider_name = None;
        assert!(dnscrypt_provider_name(&ep).is_err());
    }

    #[test]
    fn provider_name_rejects_empty_string() {
        let mut ep = make_endpoint(None);
        ep.dnscrypt_provider_name = Some("".to_string());
        assert!(dnscrypt_provider_name(&ep).is_err());
    }

    #[test]
    fn provider_name_rejects_whitespace_only() {
        let mut ep = make_endpoint(None);
        ep.dnscrypt_provider_name = Some("   ".to_string());
        assert!(dnscrypt_provider_name(&ep).is_err());
    }

    // ---- decrypt_dnscrypt_response tests ----

    #[test]
    fn decrypt_response_rejects_too_short() {
        use x25519_dalek::{PublicKey, StaticSecret};
        let sk = StaticSecret::from([1u8; 32]);
        let pk = PublicKey::from([2u8; 32]);
        let cipher = DnsCryptCipher::new(DNSCRYPT_ES_VERSION_XCHACHA, &pk, &sk).expect("xchacha cipher");
        let short = vec![0u8; 8 + DNSCRYPT_NONCE_SIZE]; // exactly at boundary, not >
        let err = decrypt_dnscrypt_response(&cipher, &short, &[0u8; 12]).unwrap_err();
        assert!(matches!(err, EncryptedDnsError::DnsCryptDecrypt(_)));
    }

    #[test]
    fn decrypt_response_rejects_bad_magic() {
        use x25519_dalek::{PublicKey, StaticSecret};
        let sk = StaticSecret::from([1u8; 32]);
        let pk = PublicKey::from([2u8; 32]);
        let cipher = DnsCryptCipher::new(DNSCRYPT_ES_VERSION_XCHACHA, &pk, &sk).expect("xchacha cipher");
        let mut response = vec![0u8; 100];
        response[..8].copy_from_slice(b"BADMAGIC");
        let err = decrypt_dnscrypt_response(&cipher, &response, &[0u8; 12]).unwrap_err();
        assert!(matches!(err, EncryptedDnsError::DnsCryptDecrypt(_)));
    }

    #[test]
    fn decrypt_response_rejects_nonce_prefix_mismatch() {
        use x25519_dalek::{PublicKey, StaticSecret};
        let sk = StaticSecret::from([1u8; 32]);
        let pk = PublicKey::from([2u8; 32]);
        let cipher = DnsCryptCipher::new(DNSCRYPT_ES_VERSION_XCHACHA, &pk, &sk).expect("xchacha cipher");
        let mut response = vec![0u8; 100];
        response[..8].copy_from_slice(&DNSCRYPT_RESPONSE_MAGIC);
        response[8..20].copy_from_slice(&[0xAA; 12]);
        let expected_prefix = [0xBB; 12];
        let err = decrypt_dnscrypt_response(&cipher, &response, &expected_prefix).unwrap_err();
        assert!(matches!(err, EncryptedDnsError::DnsCryptDecrypt(_)));
    }
}
