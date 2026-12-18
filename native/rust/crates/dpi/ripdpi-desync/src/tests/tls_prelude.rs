use super::*;
pub(super) mod adaptive;
mod multirecord;

fn tls_record_lengths(buffer: &[u8]) -> Vec<usize> {
    let mut cursor = 0usize;
    let mut lengths = Vec::new();
    while cursor + 5 <= buffer.len() {
        let len = u16::from_be_bytes([buffer[cursor + 3], buffer[cursor + 4]]) as usize;
        lengths.push(len);
        cursor += 5 + len;
    }
    assert_eq!(cursor, buffer.len());
    lengths
}

#[test]
fn tlsrandrec_profiles_adjust_fragment_lengths() {
    let fake = complete_fake_tls();
    let payload_len = fake.as_slice().len() - 5;
    let marker = (payload_len - 96) as i64;
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![tlsrandrec_step(marker, 3, 24, 40)];

    let balanced = apply_tamper(&group, fake.as_slice(), 7).expect("balanced");
    let mut tight_context = tcp_context(fake.as_slice());
    tight_context.adaptive.tlsrandrec_profile = Some(AdaptiveTlsRandRecProfile::Tight);
    let tight =
        apply_tls_prelude_steps(&group, &group.actions.tcp_chain, fake.as_slice(), 7, tight_context).expect("tight");
    let mut wide_context = tcp_context(fake.as_slice());
    wide_context.adaptive.tlsrandrec_profile = Some(AdaptiveTlsRandRecProfile::Wide);
    let wide =
        apply_tls_prelude_steps(&group, &group.actions.tcp_chain, fake.as_slice(), 7, wide_context).expect("wide");

    let balanced_lengths = tls_record_lengths(&balanced.bytes);
    let tight_lengths = tls_record_lengths(&tight.bytes);
    let wide_lengths = tls_record_lengths(&wide.bytes);

    assert_eq!(balanced_lengths.len(), 4);
    assert_eq!(tight_lengths.len(), 4);
    assert_eq!(wide_lengths.len(), 4);
    assert!(tight_lengths.iter().max() <= balanced_lengths.iter().max());
    assert!(wide_lengths.iter().max() >= balanced_lengths.iter().max());
}

#[test]
fn apply_tamper_tlsrandrec_is_noop_for_non_tls_payloads() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![tlsrandrec_step(0, 4, 16, 32)];

    let tampered = apply_tamper(&group, b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n", 7).expect("tamper http");

    assert_eq!(tampered.bytes, b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n");
}

#[test]
fn tls_prelude_leaves_non_handshake_envelopes_unchanged() {
    for standalone_fake in [false, true] {
        for (byte, value) in [(0, 0x17), (0, 0xff), (1, 0x04)] {
            let mut input = if standalone_fake { DEFAULT_FAKE_TLS.to_vec() } else { complete_fake_tls() };
            input[byte] = value;
            for step in
                [TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::absolute(64)), tlsrandrec_step(0, 4, 1, 4096)]
            {
                for tlsminor in [None, Some(3)] {
                    let mut group = DesyncGroup::new(0);
                    group.actions.tlsminor = tlsminor;
                    group.actions.tcp_chain = vec![step.clone()];
                    let context = tcp_context(&input);
                    let tampered = if standalone_fake {
                        apply_tls_prelude_steps_to_fake(&group, &group.actions.tcp_chain, &input, 7, context)
                    } else {
                        apply_tls_prelude_steps(&group, &group.actions.tcp_chain, &input, 7, context)
                    }
                    .expect("unsupported envelope is a no-op");

                    assert_eq!(tampered.bytes, input);
                    assert_eq!(tampered.tls_prelude.applied_count, 0);
                }
            }
        }
    }
}

#[test]
fn tls_prelude_preserves_payload_with_record_minor_overrides() {
    for standalone_fake in [false, true] {
        let input = if standalone_fake { DEFAULT_FAKE_TLS.to_vec() } else { rust_packet_seeds::tls_client_hello() };
        for minor in [0x01, 0x03, 0xff] {
            for step in
                [TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::absolute(64)), tlsrandrec_step(0, 4, 1, 4096)]
            {
                let mut group = DesyncGroup::new(0);
                group.actions.tlsminor = Some(minor);
                group.actions.tcp_chain = vec![step];
                let context = tcp_context(&input);
                let tampered = if standalone_fake {
                    apply_tls_prelude_steps_to_fake(&group, &group.actions.tcp_chain, &input, 7, context)
                } else {
                    apply_tls_prelude_steps(&group, &group.actions.tcp_chain, &input, 7, context)
                }
                .expect("supported handshake envelope");

                assert_eq!(tampered.tls_prelude.applied_count, 1);
                let mut payload = Vec::new();
                let mut records = tampered.bytes.as_slice();
                while !records.is_empty() {
                    let header = records.get(..5).expect("complete record header");
                    assert_eq!(&header[..3], &[0x16, 0x03, minor]);
                    let length = usize::from(u16::from_be_bytes([header[3], header[4]]));
                    assert!(length > 0);
                    payload.extend_from_slice(records.get(5..5 + length).expect("complete record payload"));
                    records = &records[5 + length..];
                }
                assert_eq!(payload, input[5..]);
            }
        }
    }
}

#[test]
fn apply_tamper_tlsrandrec_is_noop_when_marker_cannot_be_resolved() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![
        TcpChainStep::new(TcpChainStepKind::TlsRandRec, OffsetExpr::marker(OffsetBase::Method, 0))
            .with_tls_randrec_payload(TcpTlsRandRecPayload {
                fragment_count: 4,
                min_fragment_size: 16,
                max_fragment_size: 32,
            }),
    ];

    let tampered = apply_tamper(&group, DEFAULT_FAKE_TLS, 7).expect("tamper tls");

    assert_eq!(tampered.bytes, DEFAULT_FAKE_TLS);
}

#[test]
fn apply_tamper_tlsrandrec_is_noop_when_layout_is_impossible() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![tlsrandrec_step(0, 16, 4096, 4096)];

    let tampered = apply_tamper(&group, DEFAULT_FAKE_TLS, 7).expect("tamper impossible");

    assert_eq!(tampered.bytes, DEFAULT_FAKE_TLS);
}

#[test]
fn apply_tamper_tlsrandrec_rewrites_clienthello_into_expected_record_lengths() {
    let fake = complete_fake_tls();
    let payload_len = fake.as_slice().len() - 5;
    let marker = (payload_len - 96) as i64;
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![tlsrandrec_step(marker, 3, 32, 32)];

    let tampered = apply_tamper(&group, fake.as_slice(), 7).expect("tamper tlsrandrec");

    assert_eq!(tls_record_lengths(&tampered.bytes), vec![payload_len - 96, 32, 32, 32]);
    assert_eq!(tampered.bytes[0], fake.as_slice()[0]);
    assert_eq!(tampered.bytes[1], fake.as_slice()[1]);
    assert_eq!(tampered.bytes[2], fake.as_slice()[2]);
}

#[test]
fn apply_tamper_tlsrandrec_seed_changes_randomized_layout() {
    let fake = complete_fake_tls();
    let payload_len = fake.as_slice().len() - 5;
    let marker = (payload_len - 96) as i64;
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![tlsrandrec_step(marker, 3, 24, 40)];

    let seed_a = apply_tamper(&group, fake.as_slice(), 7).expect("seed a");
    let seed_b = apply_tamper(&group, fake.as_slice(), 8).expect("seed b");

    assert_ne!(seed_a.bytes, seed_b.bytes);
}

#[test]
fn apply_tamper_tlsrec_ech_extension_splits_record_at_ech_boundary() {
    let payload = rust_packet_seeds::tls_client_hello_ech();
    let markers = tls_marker_info(&payload).expect("tls markers");
    let ech_offset = markers.ech_ext_start.expect("ech extension");
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain =
        vec![TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::marker(OffsetBase::EchExt, 0))];

    let tampered = apply_tamper(&group, &payload, 7).expect("tamper tlsrec echext");

    assert_eq!(tls_record_lengths(&tampered.bytes), vec![ech_offset - 5, payload.len() - ech_offset]);
    assert_eq!(tampered.proto.kind, ripdpi_packets::IS_HTTPS);
    assert!(tampered.proto.tls.is_some());
}

#[test]
fn apply_tamper_tlsrec_ech_extension_is_noop_without_ech() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain =
        vec![TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::marker(OffsetBase::EchExt, 0))];

    let tampered = apply_tamper(&group, DEFAULT_FAKE_TLS, 7).expect("tamper tlsrec without ech");

    assert_eq!(tampered.bytes, DEFAULT_FAKE_TLS);
}

#[test]
fn apply_tamper_tlsrec_keeps_bytes_after_the_client_hello_record() {
    let mut hello = DEFAULT_FAKE_TLS.to_vec();
    let record_len = u16::try_from(hello.len() - 5).expect("record length");
    hello[3..5].copy_from_slice(&record_len.to_be_bytes());
    let change_cipher_spec = [0x14, 0x03, 0x03, 0x00, 0x01, 0x01];
    let mut input = hello.clone();
    input.extend_from_slice(&change_cipher_spec);
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::absolute(64))];

    let tampered = apply_tamper(&group, &input, 7).expect("tamper");

    assert_eq!(tampered.tls_prelude.applied_count, 1);
    assert_eq!(tampered.bytes.len(), input.len() + 5, "one extra record header, nothing dropped");
    assert!(tampered.bytes.ends_with(&change_cipher_spec), "trailing record must survive the prelude");
}

#[test]
fn apply_tamper_tlsrec_is_noop_on_incomplete_record() {
    let fake = complete_fake_tls();
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain =
        vec![TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::marker(OffsetBase::SniExt, 0))];
    let truncated = &fake.as_slice()[..fake.as_slice().len() - 40];

    let tampered = apply_tamper(&group, truncated, 7).expect("tamper truncated");

    assert_eq!(tampered.bytes, truncated);
    assert_eq!(tampered.tls_prelude.applied_count, 0);
}

#[test]
fn apply_tamper_tlsrec_never_emits_a_zero_length_record() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::absolute(0))];

    let fake = complete_fake_tls();
    let tampered = apply_tamper(&group, &fake, 7).expect("tamper offset zero");

    assert!(tls_record_lengths(&tampered.bytes).iter().all(|&len| len > 0));
    assert_eq!(tampered.tls_prelude.applied_count, 0);
}

#[test]
fn tlsrec_reframes_a_truncated_fake_but_not_a_truncated_payload() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::absolute(10))];
    let steps = group.actions.tcp_chain.clone();

    let fake = apply_tls_prelude_steps_to_fake(&group, &steps, DEFAULT_FAKE_TLS, 7, tcp_context(DEFAULT_FAKE_TLS))
        .expect("fake");
    assert_eq!(fake.tls_prelude.applied_count, 1);
    assert_eq!(tls_record_lengths(&fake.bytes).len(), 2);

    let real =
        apply_tls_prelude_steps(&group, &steps, DEFAULT_FAKE_TLS, 7, tcp_context(DEFAULT_FAKE_TLS)).expect("real");
    assert_eq!(real.tls_prelude.applied_count, 0);
    assert_eq!(real.bytes, DEFAULT_FAKE_TLS);
}

#[test]
fn tlsrec_offset_zero_skips_only_the_zero_repeat() {
    let fake = complete_fake_tls();
    let payload_len = fake.len() - 5;
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain =
        vec![TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::absolute(0).with_repeat_skip(3, 50))];

    let tampered = apply_tamper(&group, &fake, 7).expect("tamper repeated offset");

    assert_eq!(tls_record_lengths(&tampered.bytes), vec![50, 50, payload_len - 100]);
    assert_eq!(tampered.tls_prelude.applied_count, 1);
}

#[test]
fn tlsrec_repeat_budget_rejects_excess_before_emitting_a_partial_prelude() {
    let input = include_bytes!(
        "../../../../../network/crates/foundation/ripdpi-packets/tests/fixtures/curl_tls12_example_com.bin"
    );
    let mut group = DesyncGroup::new(0);
    for marker in [0, 64] {
        group.actions.tcp_chain = vec![
            TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::absolute(32)),
            TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::absolute(marker).with_repeat_skip(1025, 0)),
        ];

        assert_eq!(apply_tamper(&group, input, 7), Err(DesyncError));
    }
}

#[test]
fn tlsrec_repeat_budget_accepts_the_limit_without_duplicate_or_empty_records() {
    let input = include_bytes!(
        "../../../../../network/crates/foundation/ripdpi-packets/tests/fixtures/curl_tls12_example_com.bin"
    );
    let mut group = DesyncGroup::new(0);
    for (marker, lengths, applied_count) in [(0, vec![203], 0), (64, vec![64, 139], 1)] {
        group.actions.tcp_chain =
            vec![TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::absolute(marker).with_repeat_skip(1024, 0))];

        let tampered = apply_tamper(&group, input, 7).expect("bounded repeated offset");

        assert_eq!(tls_record_lengths(&tampered.bytes), lengths);
        assert_eq!(tampered.tls_prelude.applied_count, applied_count);
        assert_eq!(tls_handshake_payload(&tampered.bytes), input[5..]);
    }
}

#[test]
fn tlsrec_repeat_budget_keeps_a_useful_skip_after_a_duplicate_boundary() {
    let input = include_bytes!(
        "../../../../../network/crates/foundation/ripdpi-packets/tests/fixtures/curl_tls12_example_com.bin"
    );
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![
        TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::absolute(64)),
        TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::absolute(64).with_repeat_skip(2, 16)),
    ];

    let tampered = apply_tamper(&group, input, 7).expect("duplicate followed by a useful boundary");

    assert_eq!(tls_record_lengths(&tampered.bytes), vec![64, 16, 123]);
    assert_eq!(tampered.tls_prelude.applied_count, 2);
    assert_eq!(tls_handshake_payload(&tampered.bytes), input[5..]);
}

fn tls_handshake_payload(buffer: &[u8]) -> Vec<u8> {
    let mut payload = Vec::new();
    let mut cursor = 0;
    while cursor < buffer.len() {
        assert_eq!(buffer[cursor], 0x16);
        let len = usize::from(u16::from_be_bytes([buffer[cursor + 3], buffer[cursor + 4]]));
        assert!(len > 0);
        payload.extend_from_slice(&buffer[cursor + 5..cursor + 5 + len]);
        cursor += 5 + len;
    }
    assert_eq!(cursor, buffer.len());
    payload
}

#[test]
fn tls_prelude_rejects_offset_adjustment_underflow() {
    let fake = complete_fake_tls();
    let offset = OffsetExpr::marker(OffsetBase::PayloadRand, i64::MIN);
    for step in [
        TcpChainStep::new(TcpChainStepKind::TlsRec, offset),
        TcpChainStep::new(TcpChainStepKind::TlsRandRec, offset).with_tls_randrec_payload(TcpTlsRandRecPayload {
            fragment_count: 4,
            min_fragment_size: 16,
            max_fragment_size: 96,
        }),
    ] {
        let mut group = DesyncGroup::new(0);
        group.actions.tcp_chain = vec![step];

        assert_eq!(apply_tamper(&group, &fake, 0), Err(DesyncError));
    }
}

fn no_sni_client_hello() -> Vec<u8> {
    let mut body = vec![3, 3];
    body.extend_from_slice(&[0x42; 32]);
    body.extend_from_slice(&[0, 0, 2, 0xc0, 0x2f, 1, 0, 0, 0]);
    let mut handshake = vec![1];
    handshake.extend_from_slice(&(body.len() as u32).to_be_bytes()[1..]);
    handshake.extend_from_slice(&body);
    let mut record = vec![0x16, 3, 1];
    record.extend_from_slice(&(handshake.len() as u16).to_be_bytes());
    record.extend_from_slice(&handshake);
    record
}

#[test]
fn tlsminor_changes_complete_client_hello_without_sni() {
    let input = no_sni_client_hello();
    assert!(ripdpi_packets::is_tls_client_hello(&input));
    assert!(parse_tls(&input).is_none());
    for minor in [0, 1, 3, 255] {
        let mut group = DesyncGroup::new(0);
        group.actions.tlsminor = Some(minor);
        let result = apply_tamper(&group, &input, 7).expect("no-SNI version override");
        let mut expected = input.clone();
        expected[2] = minor;
        assert_eq!(result.bytes, expected);
    }
}

#[test]
fn tlsminor_leaves_incomplete_or_malformed_no_sni_client_hello_unchanged() {
    let mut group = DesyncGroup::new(0);
    group.actions.tlsminor = Some(3);
    let input = no_sni_client_hello();
    for len in 0..input.len() {
        assert_eq!(apply_tamper(&group, &input[..len], 7).unwrap().bytes, input[..len]);
    }
    for (index, byte) in [(0, 0x17), (1, 4), (5, 2), (3, 0xff), (8, 0xff), (44, 0xff), (50, 1)] {
        let mut invalid = input.clone();
        invalid[index] = byte;
        assert_eq!(apply_tamper(&group, &invalid, 7).unwrap().bytes, invalid);
    }
}
