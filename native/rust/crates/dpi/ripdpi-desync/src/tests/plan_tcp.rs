use super::*;

fn tcp_context_with_hint(payload: &[u8], tcp_segment_hint: TcpSegmentHint) -> ActivationContext {
    ActivationContext { tcp_segment_hint: Some(tcp_segment_hint), ..tcp_context(payload) }
}

fn seqovl_step(pos: i64) -> TcpChainStep {
    TcpChainStep::new(TcpChainStepKind::SeqOverlap, split_expr(pos))
        .with_seq_overlap_payload(TcpSeqOverlapPayload::profile(12))
}

#[test]
fn plan_tcp_rejects_extreme_marker_offsets_without_panicking() {
    let payload = b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n";
    for delta in [i64::MIN, i64::MAX] {
        let mut group = DesyncGroup::new(0);
        group.actions.tcp_chain = vec![TcpChainStep::new(TcpChainStepKind::Split, OffsetExpr::host(delta))];

        assert_eq!(plan_tcp(&group, payload, 7, 64, tcp_context(payload)), Err(DesyncError));
    }
}

#[test]
fn plan_tcp_rejects_send_offset_before_cursor() {
    let payload = b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n";
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![
        TcpChainStep::new(TcpChainStepKind::Split, split_expr(8)),
        TcpChainStep::new(TcpChainStepKind::Split, split_expr(4)),
    ];

    assert!(plan_tcp(&group, payload, 7, 64, tcp_context(payload)).is_err());
}

#[test]
fn tcp_segment_hint_budget_uses_fallback_order() {
    assert_eq!(
        TcpSegmentHint { snd_mss: Some(96), advmss: Some(120), pmtu: Some(1500), ip_header_overhead: 40 }
            .adaptive_budget(),
        96,
    );
    assert_eq!(
        TcpSegmentHint { snd_mss: Some(63), advmss: Some(120), pmtu: Some(1500), ip_header_overhead: 40 }
            .adaptive_budget(),
        120,
    );
    assert_eq!(
        TcpSegmentHint { snd_mss: None, advmss: Some(63), pmtu: Some(1500), ip_header_overhead: 40 }.adaptive_budget(),
        1460,
    );
    assert_eq!(
        TcpSegmentHint { snd_mss: None, advmss: None, pmtu: None, ip_header_overhead: 40 }.adaptive_budget(),
        1448,
    );
}

#[test]
fn plan_tcp_auto_host_uses_hint_budget_and_semantic_markers() {
    let markers = http_marker_info(DEFAULT_FAKE_HTTP).expect("http markers");
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain =
        vec![TcpChainStep::new(TcpChainStepKind::Split, OffsetExpr::adaptive(OffsetBase::AutoHost))];

    let plan = plan_tcp(
        &group,
        DEFAULT_FAKE_HTTP,
        7,
        64,
        tcp_context_with_hint(
            DEFAULT_FAKE_HTTP,
            TcpSegmentHint {
                snd_mss: None,
                advmss: None,
                pmtu: Some(markers.host_end as i64 + 40),
                ip_header_overhead: 40,
            },
        ),
    )
    .expect("adaptive host plan");

    assert_eq!(
        plan.steps,
        vec![PlannedStep {
            kind: TcpChainStepKind::Split,
            start: 0,
            end: markers.host_end as i64,
            source_send_step_index: Some(0)
        }]
    );
}

#[test]
fn plan_tcp_auto_marker_is_cursor_aware_across_chain_steps() {
    let markers = http_marker_info(DEFAULT_FAKE_HTTP).expect("http markers");
    let host = &DEFAULT_FAKE_HTTP[markers.host_start..markers.host_end];
    let (sld_start, sld_end) = second_level_domain_span(host).expect("sld span");
    let midsld = (markers.host_start + sld_start + ((sld_end - sld_start) / 2)) as i64;
    let remaining = DEFAULT_FAKE_HTTP.len().saturating_sub(markers.host_start);
    let target_end = markers.host_start as i64 + ((remaining.max(1) / 2) as i64);
    let expected_second_end = if markers.host_end as i64 <= target_end { markers.host_end as i64 } else { midsld };

    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![
        TcpChainStep::new(TcpChainStepKind::Split, OffsetExpr::marker(OffsetBase::Host, 0)),
        TcpChainStep::new(TcpChainStepKind::Split, OffsetExpr::adaptive(OffsetBase::AutoHost)),
    ];

    let plan = plan_tcp(&group, DEFAULT_FAKE_HTTP, 7, 64, tcp_context(DEFAULT_FAKE_HTTP)).expect("cursor-aware plan");

    assert_eq!(
        plan.steps[0],
        PlannedStep {
            kind: TcpChainStepKind::Split,
            start: 0,
            end: markers.host_start as i64,
            source_send_step_index: Some(0)
        }
    );
    assert_eq!(
        plan.steps[1],
        PlannedStep {
            kind: TcpChainStepKind::Split,
            start: markers.host_start as i64,
            end: expected_second_end,
            source_send_step_index: Some(1)
        },
    );
}

#[test]
fn plan_tcp_auto_marker_falls_back_to_payload_target_without_semantics() {
    let payload = b"plain payload without semantic markers";
    let expected = (payload.len() / 2).max(1) as i64;
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain =
        vec![TcpChainStep::new(TcpChainStepKind::Split, OffsetExpr::adaptive(OffsetBase::AutoBalanced))];

    let plan = plan_tcp(&group, payload, 7, 64, tcp_context(payload)).expect("fallback plan");

    assert_eq!(
        plan.steps,
        vec![PlannedStep { kind: TcpChainStepKind::Split, start: 0, end: expected, source_send_step_index: Some(0) }]
    );
}

#[test]
fn plan_tcp_tlsrec_supports_adaptive_marker_resolution() {
    for (payload, boundary) in super::tls_prelude::adaptive::captured_hellos() {
        let mut auto_group = DesyncGroup::new(0);
        auto_group.actions.tcp_chain =
            vec![TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::adaptive(OffsetBase::AutoSniExt))];
        let mut explicit_group = DesyncGroup::new(0);
        explicit_group.actions.tcp_chain =
            vec![TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::marker(OffsetBase::SniExt, 0))];
        let context = tcp_context_with_hint(
            payload,
            TcpSegmentHint { snd_mss: Some(boundary as i64), advmss: None, pmtu: None, ip_header_overhead: 40 },
        );

        let auto_plan = plan_tcp(&auto_group, payload, 7, 64, context).expect("auto tlsrec plan");
        let explicit_plan =
            plan_tcp(&explicit_group, payload, 7, 64, tcp_context(payload)).expect("explicit tlsrec plan");

        for plan in [&auto_plan, &explicit_plan] {
            assert_eq!(plan.tls_prelude.applied_count, 1);
            super::tls_prelude::adaptive::assert_record_reassembly(payload, &plan.tampered, boundary, 2);
        }
        assert_eq!(auto_plan.tampered, explicit_plan.tampered);
    }
}

#[test]
fn plan_tcp_tlsrandrec_supports_adaptive_marker_resolution() {
    for (payload, boundary) in super::tls_prelude::adaptive::captured_hellos() {
        let mut auto_group = DesyncGroup::new(0);
        auto_group.actions.tcp_chain = vec![
            TcpChainStep::new(TcpChainStepKind::TlsRandRec, OffsetExpr::adaptive(OffsetBase::AutoSniExt))
                .with_tls_randrec_payload(TcpTlsRandRecPayload {
                    fragment_count: 4,
                    min_fragment_size: 16,
                    max_fragment_size: 64,
                }),
        ];
        let mut explicit_group = DesyncGroup::new(0);
        explicit_group.actions.tcp_chain = vec![
            TcpChainStep::new(TcpChainStepKind::TlsRandRec, OffsetExpr::marker(OffsetBase::SniExt, 0))
                .with_tls_randrec_payload(TcpTlsRandRecPayload {
                    fragment_count: 4,
                    min_fragment_size: 16,
                    max_fragment_size: 64,
                }),
        ];
        let context = tcp_context_with_hint(
            payload,
            TcpSegmentHint { snd_mss: Some(boundary as i64), advmss: None, pmtu: None, ip_header_overhead: 40 },
        );

        let auto_plan = plan_tcp(&auto_group, payload, 7, 64, context).expect("auto tlsrandrec plan");
        let explicit_plan =
            plan_tcp(&explicit_group, payload, 7, 64, tcp_context(payload)).expect("explicit tlsrandrec plan");

        for plan in [&auto_plan, &explicit_plan] {
            assert_eq!(plan.tls_prelude.applied_count, 1);
            super::tls_prelude::adaptive::assert_record_reassembly(payload, &plan.tampered, boundary, 5);
        }
        assert_eq!(auto_plan.tampered, explicit_plan.tampered);
    }
}

#[test]
fn plan_tcp_split_ech_extension_uses_ech_boundary() {
    let payload = rust_packet_seeds::tls_client_hello_ech();
    let markers = tls_marker_info(&payload).expect("tls markers");
    let ech_offset = markers.ech_ext_start.expect("ech extension") as i64;
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain =
        vec![TcpChainStep::new(TcpChainStepKind::Split, OffsetExpr::marker(OffsetBase::EchExt, 0))];

    let plan = plan_tcp(&group, &payload, 7, 64, tcp_context(&payload)).expect("plan split echext");

    assert_eq!(
        plan.steps,
        vec![PlannedStep { kind: TcpChainStepKind::Split, start: 0, end: ech_offset, source_send_step_index: Some(0) }]
    );
    assert_eq!(
        plan.actions,
        vec![
            DesyncAction::Write(payload[..ech_offset as usize].to_vec()),
            DesyncAction::AwaitWritable,
            DesyncAction::Write(payload[ech_offset as usize..].to_vec()),
        ]
    );
}

#[test]
fn plan_tcp_split_ech_extension_is_noop_when_ech_is_absent() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain =
        vec![TcpChainStep::new(TcpChainStepKind::Split, OffsetExpr::marker(OffsetBase::EchExt, 0))];

    let plan =
        plan_tcp(&group, DEFAULT_FAKE_TLS, 7, 64, tcp_context(DEFAULT_FAKE_TLS)).expect("plan split without ech");

    assert!(plan.steps.is_empty());
    assert_eq!(plan.actions, vec![DesyncAction::Write(DEFAULT_FAKE_TLS.to_vec())]);
}

#[test]
fn plan_tcp_prefers_adaptive_split_hint_when_candidate_is_valid() {
    let markers = http_marker_info(DEFAULT_FAKE_HTTP).expect("http markers");
    let host = &DEFAULT_FAKE_HTTP[markers.host_start..markers.host_end];
    let (sld_start, sld_end) = second_level_domain_span(host).expect("sld span");
    let midsld = (markers.host_start + sld_start + ((sld_end - sld_start) / 2)) as i64;
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain =
        vec![TcpChainStep::new(TcpChainStepKind::Split, OffsetExpr::adaptive(OffsetBase::AutoHost))];
    let mut hinted = tcp_context_with_hint(
        DEFAULT_FAKE_HTTP,
        TcpSegmentHint { snd_mss: None, advmss: None, pmtu: Some(midsld + 40), ip_header_overhead: 40 },
    );
    hinted.adaptive.split_offset_base = Some(OffsetBase::MidSld);

    let plan = plan_tcp(&group, DEFAULT_FAKE_HTTP, 7, 64, hinted).expect("hinted split plan");

    assert_eq!(
        plan.steps,
        vec![PlannedStep { kind: TcpChainStepKind::Split, start: 0, end: midsld, source_send_step_index: Some(0) }]
    );
}

#[test]
fn plan_tcp_split_emits_chunk_and_tail_actions() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain.push(TcpChainStep::new(TcpChainStepKind::Split, split_expr(5)));
    let payload = b"hello world";

    let plan = plan_tcp(&group, payload, 7, 64, tcp_context(payload)).expect("plan split tcp");

    assert_eq!(plan.tampered, payload);
    assert_eq!(
        plan.steps,
        vec![PlannedStep { kind: TcpChainStepKind::Split, start: 0, end: 5, source_send_step_index: Some(0) }]
    );
    assert_eq!(
        plan.actions,
        vec![
            DesyncAction::Write(b"hello".to_vec()),
            DesyncAction::AwaitWritable,
            DesyncAction::Write(b" world".to_vec()),
        ]
    );
}

#[test]
fn plan_tcp_seqovl_keeps_kind_when_supported_in_first_window() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain.push(seqovl_step(5));
    let payload = b"hello world";
    let mut context = tcp_context(payload);
    context.seqovl_supported = true;

    let plan = plan_tcp(&group, payload, 7, 64, context).expect("plan seqovl tcp");

    assert_eq!(
        plan.steps,
        vec![PlannedStep { kind: TcpChainStepKind::SeqOverlap, start: 0, end: 5, source_send_step_index: Some(0) }]
    );
    assert_eq!(plan.actions.len(), 1);
    match &plan.actions[0] {
        DesyncAction::WriteSeqOverlap { real_chunk, fake_prefix, remainder, .. } => {
            assert_eq!(real_chunk, b"hello");
            assert_eq!(fake_prefix.len(), 12); // overlap_size from seqovl_step
            assert_eq!(remainder, b" world");
        }
        other => panic!("expected WriteSeqOverlap, got {other:?}"),
    }
}

#[test]
fn plan_tcp_seqovl_keeps_semantic_step_when_capability_is_absent() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain.push(seqovl_step(5));
    let payload = b"hello world";

    let plan = plan_tcp(&group, payload, 7, 64, tcp_context(payload)).expect("plan seqovl semantic fallback");

    assert_eq!(
        plan.steps,
        vec![PlannedStep { kind: TcpChainStepKind::SeqOverlap, start: 0, end: 5, source_send_step_index: Some(0) }]
    );
    assert_eq!(plan.actions.len(), 1);
    match &plan.actions[0] {
        DesyncAction::WriteSeqOverlap { real_chunk, fake_prefix, remainder, .. } => {
            assert_eq!(real_chunk, b"hello");
            assert_eq!(fake_prefix.len(), 12);
            assert_eq!(remainder, b" world");
        }
        other => panic!("expected WriteSeqOverlap, got {other:?}"),
    }
}

#[test]
fn plan_tcp_seqovl_degrades_to_split_outside_first_1500_stream_bytes() {
    let payload = vec![b'a'; 1_601];
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain.push(seqovl_step(1_501));
    let mut context = tcp_context(&payload);
    context.seqovl_supported = true;

    let plan = plan_tcp(&group, &payload, 7, 64, context).expect("plan seqovl out-of-window");

    assert_eq!(
        plan.steps,
        vec![PlannedStep { kind: TcpChainStepKind::Split, start: 0, end: 1_501, source_send_step_index: Some(0) }]
    );
    assert_eq!(
        plan.actions,
        vec![DesyncAction::Write(vec![b'a'; 1_501]), DesyncAction::AwaitWritable, DesyncAction::Write(vec![b'a'; 100]),]
    );
}

#[test]
fn plan_tcp_seqovl_keeps_kind_when_large_first_write_still_splits_inside_first_window() {
    let payload = vec![b'a'; 1_601];
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain.push(seqovl_step(1_500));
    let mut context = tcp_context(&payload);
    context.seqovl_supported = true;

    let plan = plan_tcp(&group, &payload, 7, 64, context).expect("plan seqovl large first write");

    assert_eq!(
        plan.steps,
        vec![PlannedStep { kind: TcpChainStepKind::SeqOverlap, start: 0, end: 1_500, source_send_step_index: Some(0) }]
    );
    assert_eq!(plan.actions.len(), 1);
    match &plan.actions[0] {
        DesyncAction::WriteSeqOverlap { real_chunk, fake_prefix, remainder, .. } => {
            assert_eq!(real_chunk.len(), 1_500);
            assert_eq!(fake_prefix.len(), 12);
            assert_eq!(remainder.len(), 101);
        }
        other => panic!("expected WriteSeqOverlap, got {other:?}"),
    }
}

#[test]
fn plan_tcp_fake_uses_fake_chunk_then_original_tail() {
    let mut group = DesyncGroup::new(0);
    group.actions.ttl = Some(9);
    group.actions.fake_data = Some(b"FAKEPAYLOAD".to_vec());
    group.actions.tcp_chain.push(TcpChainStep::new(TcpChainStepKind::Fake, split_expr(4)));
    let payload = b"hello world";

    let plan = plan_tcp(&group, payload, 3, 32, tcp_context(payload)).expect("plan fake tcp");

    assert_eq!(
        plan.actions,
        vec![
            DesyncAction::SetTtl(9),
            DesyncAction::Write(b"FAKE".to_vec()),
            DesyncAction::AwaitWritable,
            DesyncAction::RestoreDefaultTtl,
            DesyncAction::SetTtl(32),
            DesyncAction::Write(b"o world".to_vec()),
        ]
    );
}

#[test]
fn plan_tcp_ipfrag2_emits_fragmented_first_write() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain.push(TcpChainStep::new(TcpChainStepKind::IpFrag2, split_expr(5)));
    let payload = b"hello world";

    let plan = plan_tcp(&group, payload, 7, 64, tcp_context(payload)).expect("plan ipfrag2 tcp");

    assert_eq!(
        plan.steps,
        vec![PlannedStep { kind: TcpChainStepKind::IpFrag2, start: 0, end: 5, source_send_step_index: Some(0) }]
    );
    assert_eq!(
        plan.actions,
        vec![DesyncAction::WriteIpFragmentedTcp {
            bytes: payload.to_vec(),
            split_offset: 5,
            disorder: false,
            ipv6_ext: ripdpi_ipfrag::Ipv6ExtHeaders::default()
        }],
    );
}

#[test]
fn plan_tcp_ipfrag2_falls_back_after_first_round() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain.push(TcpChainStep::new(TcpChainStepKind::IpFrag2, split_expr(5)));
    // Reach round 2 explicitly; ipfrag2 itself must still refuse to fragment there.
    group.set_round_activation(Some(NumericRange::new(1, 2)));
    let payload = b"hello world";
    let mut context = tcp_context(payload);
    context.round = 2;

    let plan = plan_tcp(&group, payload, 7, 64, context).expect("plan ipfrag2 tcp fallback");

    assert_eq!(
        plan.steps,
        vec![PlannedStep { kind: TcpChainStepKind::Split, start: 0, end: 11, source_send_step_index: Some(0) }]
    );
    assert_eq!(plan.actions, vec![DesyncAction::Write(payload.to_vec())]);
}

#[test]
fn plan_tcp_fake_prefers_resolved_fake_ttl_over_group_ttl() {
    let mut group = DesyncGroup::new(0);
    group.actions.ttl = Some(9);
    group.actions.fake_data = Some(b"FAKEPAYLOAD".to_vec());
    group.actions.tcp_chain.push(TcpChainStep::new(TcpChainStepKind::Fake, split_expr(4)));
    let payload = b"hello world";
    let mut context = tcp_context(payload);
    context.resolved_fake_ttl = Some(5);

    let plan = plan_tcp(&group, payload, 3, 32, context).expect("plan fake tcp");

    assert_eq!(
        plan.actions,
        vec![
            DesyncAction::SetTtl(5),
            DesyncAction::Write(b"FAKE".to_vec()),
            DesyncAction::AwaitWritable,
            DesyncAction::RestoreDefaultTtl,
            DesyncAction::SetTtl(32),
            DesyncAction::Write(b"o world".to_vec()),
        ]
    );
}

#[test]
fn plan_tcp_fakedsplit_keeps_fake_step_when_split_is_valid() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![TcpChainStep::new(TcpChainStepKind::FakeSplit, split_expr(4))];
    let payload = b"abcdefgh";

    let plan = plan_tcp(&group, payload, 5, 32, tcp_context(payload)).expect("plan fakedsplit tcp");

    assert_eq!(
        plan.steps,
        vec![PlannedStep { kind: TcpChainStepKind::FakeSplit, start: 0, end: 4, source_send_step_index: Some(0) }]
    );
    assert_eq!(
        plan.actions,
        vec![DesyncAction::Write(b"abcd".to_vec()), DesyncAction::AwaitWritable, DesyncAction::Write(b"efgh".to_vec()),]
    );
}

#[test]
fn plan_tcp_fakedsplit_preserves_fake_step_when_second_region_is_empty() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![TcpChainStep::new(TcpChainStepKind::FakeSplit, split_expr(8))];
    let payload = b"abcdefgh";

    let plan = plan_tcp(&group, payload, 5, 32, tcp_context(payload)).expect("plan fakedsplit tcp");

    assert_eq!(
        plan.steps,
        vec![PlannedStep { kind: TcpChainStepKind::FakeSplit, start: 0, end: 8, source_send_step_index: Some(0) }]
    );
}

#[test]
fn plan_tcp_fakeddisorder_keeps_fake_step_when_split_is_valid() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![TcpChainStep::new(TcpChainStepKind::FakeDisorder, split_expr(3))];
    let payload = b"abcdef";

    let plan = plan_tcp(&group, payload, 5, 32, tcp_context(payload)).expect("plan fakeddisorder tcp");

    assert_eq!(
        plan.steps,
        vec![PlannedStep { kind: TcpChainStepKind::FakeDisorder, start: 0, end: 3, source_send_step_index: Some(0) }]
    );
    assert_eq!(
        plan.actions,
        vec![
            DesyncAction::SetTtl(8),
            DesyncAction::Write(b"abc".to_vec()),
            DesyncAction::AwaitWritable,
            DesyncAction::RestoreDefaultTtl,
            DesyncAction::SetTtl(32),
            DesyncAction::Write(b"def".to_vec()),
        ]
    );
}

#[test]
fn plan_tcp_fakeddisorder_preserves_fake_step_when_second_region_is_empty() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![TcpChainStep::new(TcpChainStepKind::FakeDisorder, split_expr(6))];
    let payload = b"abcdef";

    let plan = plan_tcp(&group, payload, 5, 32, tcp_context(payload)).expect("plan fakeddisorder tcp");

    assert_eq!(
        plan.steps,
        vec![PlannedStep { kind: TcpChainStepKind::FakeDisorder, start: 0, end: 6, source_send_step_index: Some(0) }]
    );
}

#[test]
fn plan_tcp_fake_approx_steps_support_adaptive_markers() {
    let markers = http_marker_info(DEFAULT_FAKE_HTTP).expect("http markers");
    let mut split_group = DesyncGroup::new(0);
    split_group.actions.tcp_chain =
        vec![TcpChainStep::new(TcpChainStepKind::FakeSplit, OffsetExpr::adaptive(OffsetBase::AutoHost))];
    let mut disorder_group = DesyncGroup::new(0);
    disorder_group.actions.tcp_chain =
        vec![TcpChainStep::new(TcpChainStepKind::FakeDisorder, OffsetExpr::adaptive(OffsetBase::AutoHost))];

    let split_plan = plan_tcp(
        &split_group,
        DEFAULT_FAKE_HTTP,
        7,
        64,
        tcp_context_with_hint(
            DEFAULT_FAKE_HTTP,
            TcpSegmentHint {
                snd_mss: None,
                advmss: None,
                pmtu: Some(markers.host_start as i64 + 40),
                ip_header_overhead: 40,
            },
        ),
    )
    .expect("adaptive fakedsplit");
    let disorder_plan = plan_tcp(
        &disorder_group,
        DEFAULT_FAKE_HTTP,
        7,
        64,
        tcp_context_with_hint(
            DEFAULT_FAKE_HTTP,
            TcpSegmentHint {
                snd_mss: None,
                advmss: None,
                pmtu: Some(markers.host_start as i64 + 40),
                ip_header_overhead: 40,
            },
        ),
    )
    .expect("adaptive fakeddisorder");

    assert_eq!(
        split_plan.steps[0],
        PlannedStep {
            kind: TcpChainStepKind::FakeSplit,
            start: 0,
            end: markers.host_start as i64,
            source_send_step_index: Some(0)
        }
    );
    assert_eq!(
        disorder_plan.steps[0],
        PlannedStep {
            kind: TcpChainStepKind::FakeDisorder,
            start: 0,
            end: markers.host_start as i64,
            source_send_step_index: Some(0)
        },
    );
}

#[test]
fn plan_tcp_disorder_emits_ttl_write_await_restore() {
    let mut group = DesyncGroup::new(0);
    // The fake TTL must not reach the disorder chunk (byedpi `--disorder` uses TTL 1).
    group.actions.ttl = Some(5);
    group.actions.tcp_chain.push(TcpChainStep::new(TcpChainStepKind::Disorder, split_expr(3)));
    let payload = b"abcdef";

    let plan = plan_tcp(&group, payload, 1, 0, tcp_context(payload)).expect("plan disorder tcp");

    assert_eq!(
        plan.actions,
        vec![
            DesyncAction::SetTtl(1),
            DesyncAction::Write(b"abc".to_vec()),
            DesyncAction::AwaitWritable,
            DesyncAction::RestoreDefaultTtl,
            DesyncAction::Write(b"def".to_vec()),
        ]
    );
}

#[test]
fn plan_tcp_clamps_offset_past_payload_end() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain.push(TcpChainStep::new(TcpChainStepKind::Disorder, split_expr(500)));
    let payload = b"abcdef";

    let plan = plan_tcp(&group, payload, 1, 0, tcp_context(payload)).expect("offset past the end is clamped");

    assert_eq!(
        plan.steps,
        vec![PlannedStep { kind: TcpChainStepKind::Disorder, start: 0, end: 6, source_send_step_index: Some(0) }]
    );
    assert_eq!(
        plan.actions,
        vec![
            DesyncAction::SetTtl(1),
            DesyncAction::Write(b"abcdef".to_vec()),
            DesyncAction::AwaitWritable,
            DesyncAction::RestoreDefaultTtl,
        ]
    );
}

#[test]
fn plan_tcp_unfiltered_chain_applies_to_the_first_round_only() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain.push(TcpChainStep::new(TcpChainStepKind::Disorder, split_expr(3)));
    let payload = b"abcdef";
    let later_round = ActivationContext { round: 2, ..tcp_context(payload) };

    let first = plan_tcp(&group, payload, 1, 0, tcp_context(payload)).expect("plan round 1");
    let later = plan_tcp(&group, payload, 1, 0, later_round).expect("plan round 2");

    assert_eq!(first.steps.len(), 1);
    assert!(later.steps.is_empty());
    assert_eq!(later.actions, vec![DesyncAction::Write(payload.to_vec())]);

    // An explicit round range on the group or on a step selects later rounds.
    let mut group_filtered = group.clone();
    group_filtered.set_round_activation(Some(NumericRange::new(1, 3)));
    let mut step_filtered = DesyncGroup::new(0);
    step_filtered.actions.tcp_chain.push(
        TcpChainStep::new(TcpChainStepKind::Disorder, split_expr(3)).with_activation_filter(Some(ActivationFilter {
            round: Some(NumericRange::new(2, 2)),
            ..Default::default()
        })),
    );
    for explicit in [group_filtered, step_filtered] {
        let plan = plan_tcp(&explicit, payload, 1, 0, later_round).expect("plan explicit round 2");
        assert_eq!(plan.steps.len(), 1);
    }
}

#[test]
fn plan_tcp_oob_emits_write_urgent() {
    let mut group = DesyncGroup::new(0);
    group.actions.oob_data = Some(b'Z');
    group.actions.tcp_chain.push(TcpChainStep::new(TcpChainStepKind::Oob, split_expr(4)));
    let payload = b"abcdefgh";

    let plan = plan_tcp(&group, payload, 2, 0, tcp_context(payload)).expect("plan oob tcp");

    assert_eq!(
        plan.actions,
        vec![
            DesyncAction::WriteUrgent { prefix: b"abcd".to_vec(), urgent_byte: b'Z' },
            DesyncAction::AwaitWritable,
            DesyncAction::Write(b"efgh".to_vec()),
        ]
    );
}

#[test]
fn plan_tcp_disoob_combines_ttl_and_urgent() {
    let mut group = DesyncGroup::new(0);
    group.actions.oob_data = Some(b'X');
    group.actions.tcp_chain.push(TcpChainStep::new(TcpChainStepKind::Disoob, split_expr(2)));
    let payload = b"abcdef";

    let plan = plan_tcp(&group, payload, 0, 0, tcp_context(payload)).expect("plan disoob tcp");

    assert_eq!(
        plan.actions,
        vec![
            DesyncAction::SetTtl(1),
            DesyncAction::WriteUrgent { prefix: b"ab".to_vec(), urgent_byte: b'X' },
            DesyncAction::AwaitWritable,
            DesyncAction::RestoreDefaultTtl,
            DesyncAction::Write(b"cdef".to_vec()),
        ]
    );
}

#[test]
fn plan_tcp_urgent_steps_emit_once_in_the_initial_buffer() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![
        TcpChainStep::new(TcpChainStepKind::Oob, split_expr(2)),
        TcpChainStep::new(TcpChainStepKind::Disoob, split_expr(4)),
        TcpChainStep::new(TcpChainStepKind::Oob, split_expr(6)),
    ];
    let payload = b"abcdefgh";
    let plan = plan_tcp(&group, payload, 0, 64, tcp_context(payload)).expect("plan urgent chain");

    assert_eq!(
        plan.steps.iter().map(|step| step.kind).collect::<Vec<_>>(),
        vec![TcpChainStepKind::Oob, TcpChainStepKind::Split, TcpChainStepKind::Split],
    );
    assert_eq!(plan.actions.iter().filter(|action| matches!(action, DesyncAction::WriteUrgent { .. })).count(), 1);
    assert!(!plan.actions.iter().any(|action| matches!(action, DesyncAction::SetTtl(_))));
}

#[test]
fn plan_tcp_urgent_steps_lower_to_split_outside_the_initial_buffer() {
    let payload = b"abcdef";
    for kind in [TcpChainStepKind::Oob, TcpChainStepKind::Disoob] {
        for (round, stream_start) in [(2, 0), (1, 6), (2, 6)] {
            let mut group = DesyncGroup::new(0);
            group.actions.tcp_chain.push(TcpChainStep::new(kind, split_expr(2)));
            let context = ActivationContext { round, stream_start, ..tcp_context(payload) };
            let plan = plan_tcp(&group, payload, 0, 64, context).expect("plan later urgent step");

            assert!(
                plan.steps.iter().all(|step| step.kind == TcpChainStepKind::Split),
                "{kind:?} {round} {stream_start}"
            );
            let written = plan
                .actions
                .iter()
                .map(|action| match action {
                    DesyncAction::Write(bytes) => Ok(bytes.as_slice()),
                    DesyncAction::AwaitWritable => Ok(&[][..]),
                    other => Err(format!("{other:?}")),
                })
                .collect::<Result<Vec<_>, _>>()
                .expect("only ordinary writes");
            assert_eq!(written.concat(), payload);
        }
    }
}

#[test]
fn plan_tcp_urgent_steps_do_not_emit_for_empty_original_payloads() {
    for payload in [b"".as_slice(), b"padding".as_slice()] {
        for kind in [TcpChainStepKind::Oob, TcpChainStepKind::Disoob] {
            let mut group = DesyncGroup::new(0);
            group.actions.tcp_chain.push(TcpChainStep::new(kind, split_expr(0)));
            let context = ActivationContext { payload_size: 0, ..tcp_context(payload) };
            let plan = plan_tcp(&group, payload, 0, 64, context).expect("plan empty urgent payload");

            assert_eq!(plan.steps[0].kind, TcpChainStepKind::Split);
            assert!(
                !plan
                    .actions
                    .iter()
                    .any(|action| matches!(action, DesyncAction::WriteUrgent { .. } | DesyncAction::SetTtl(_)))
            );
        }
    }
}

#[test]
fn plan_tcp_urgent_steps_reject_unsupported_native_repeats_and_skip() {
    let payload = b"abcdef";
    for kind in [TcpChainStepKind::Oob, TcpChainStepKind::Disoob] {
        for (repeats, skip) in [(-1, 0), (2, 0), (1, 1), (0, -1)] {
            let mut group = DesyncGroup::new(0);
            group
                .actions
                .tcp_chain
                .push(TcpChainStep::new(kind, OffsetExpr::absolute(2).with_repeat_skip(repeats, skip)));
            assert!(plan_tcp(&group, payload, 0, 64, tcp_context(payload)).is_err());
        }
    }
}

#[test]
fn plan_tcp_chain_preserves_tlsrec_prelude_and_send_step_order() {
    let fake = complete_fake_tls();
    let mut group = DesyncGroup::new(0);
    group.actions.fake_data = Some(b"FAKEPAYLOAD".to_vec());
    group.actions.tlsminor = Some(1);
    group.actions.tcp_chain = vec![
        TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::marker(OffsetBase::ExtLen, 0)),
        TcpChainStep::new(TcpChainStepKind::Fake, split_expr(4)),
        TcpChainStep::new(TcpChainStepKind::Split, split_expr(7)),
    ];

    let plan = plan_tcp(&group, fake.as_slice(), 9, 32, tcp_context(fake.as_slice())).expect("plan chained tcp");

    assert_eq!(
        plan.steps,
        vec![
            PlannedStep { kind: TcpChainStepKind::Fake, start: 0, end: 4, source_send_step_index: Some(0) },
            PlannedStep { kind: TcpChainStepKind::Split, start: 4, end: 7, source_send_step_index: Some(1) },
        ]
    );
    assert_eq!(plan.tampered[2], 1);
    assert!(plan.tampered.len() > fake.as_slice().len());
}

#[test]
fn plan_tcp_multidisorder_groups_terminal_markers_into_logical_segments() {
    let markers = http_marker_info(DEFAULT_FAKE_HTTP).expect("http markers");
    let host = &DEFAULT_FAKE_HTTP[markers.host_start..markers.host_end];
    let (sld_start, sld_end) = second_level_domain_span(host).expect("sld span");
    let midsld = (markers.host_start + sld_start + ((sld_end - sld_start) / 2)) as i64;
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![
        TcpChainStep::new(TcpChainStepKind::MultiDisorder, OffsetExpr::marker(OffsetBase::Host, 0)),
        TcpChainStep::new(TcpChainStepKind::MultiDisorder, OffsetExpr::marker(OffsetBase::MidSld, 0)),
    ];

    let plan = plan_tcp(&group, DEFAULT_FAKE_HTTP, 9, 32, tcp_context(DEFAULT_FAKE_HTTP)).expect("plan multidisorder");

    assert!(plan.actions.is_empty());
    assert_eq!(
        plan.steps,
        vec![
            PlannedStep {
                kind: TcpChainStepKind::MultiDisorder,
                start: 0,
                end: markers.host_start as i64,
                source_send_step_index: Some(0)
            },
            PlannedStep {
                kind: TcpChainStepKind::MultiDisorder,
                start: markers.host_start as i64,
                end: midsld,
                source_send_step_index: Some(1)
            },
            PlannedStep {
                kind: TcpChainStepKind::MultiDisorder,
                start: midsld,
                end: plan.tampered.len() as i64,
                source_send_step_index: None
            },
        ]
    );
}

#[test]
fn plan_tcp_multidisorder_resolves_semantic_tls_markers_after_tlsrec_prelude() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![
        TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::marker(OffsetBase::ExtLen, 0)),
        TcpChainStep::new(TcpChainStepKind::MultiDisorder, OffsetExpr::marker(OffsetBase::SniExt, 0)),
        TcpChainStep::new(TcpChainStepKind::MultiDisorder, OffsetExpr::marker(OffsetBase::MidSld, 0)),
    ];
    let prelude_steps = group.actions.tcp_chain[..1].to_vec();
    let tampered = apply_tls_prelude_steps(&group, &prelude_steps, DEFAULT_FAKE_TLS, 9, tcp_context(DEFAULT_FAKE_TLS))
        .expect("tampered tlsrec payload");
    let mut info = ProtoInfo::default();
    let mut rng = OracleRng::seeded(9);
    let sniext = gen_offset(
        OffsetExpr::marker(OffsetBase::SniExt, 0),
        &tampered.bytes,
        tampered.bytes.len(),
        0,
        &mut info,
        &mut rng,
    )
    .expect("resolve tls sni extension in reserialized client hello");
    let midsld = gen_offset(
        OffsetExpr::marker(OffsetBase::MidSld, 0),
        &tampered.bytes,
        tampered.bytes.len(),
        0,
        &mut info,
        &mut rng,
    )
    .expect("resolve midsld in reserialized client hello");

    let plan =
        plan_tcp(&group, DEFAULT_FAKE_TLS, 9, 32, tcp_context(DEFAULT_FAKE_TLS)).expect("plan tlsrec multidisorder");

    assert!(plan.actions.is_empty());
    assert_eq!(plan.tampered, tampered.bytes);
    assert_eq!(
        plan.steps,
        vec![
            PlannedStep {
                kind: TcpChainStepKind::MultiDisorder,
                start: 0,
                end: sniext,
                source_send_step_index: Some(0)
            },
            PlannedStep {
                kind: TcpChainStepKind::MultiDisorder,
                start: sniext,
                end: midsld,
                source_send_step_index: Some(1)
            },
            PlannedStep {
                kind: TcpChainStepKind::MultiDisorder,
                start: midsld,
                end: plan.tampered.len() as i64,
                source_send_step_index: None
            },
        ]
    );
}

#[test]
fn plan_tcp_multidisorder_sorts_resolved_markers_before_segmenting() {
    let markers = http_marker_info(DEFAULT_FAKE_HTTP).expect("http markers");
    let host = &DEFAULT_FAKE_HTTP[markers.host_start..markers.host_end];
    let (sld_start, sld_end) = second_level_domain_span(host).expect("sld span");
    let midsld = (markers.host_start + sld_start + ((sld_end - sld_start) / 2)) as i64;
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![
        TcpChainStep::new(TcpChainStepKind::MultiDisorder, OffsetExpr::marker(OffsetBase::MidSld, 0)),
        TcpChainStep::new(TcpChainStepKind::MultiDisorder, OffsetExpr::marker(OffsetBase::Host, 0)),
    ];

    let plan = plan_tcp(&group, DEFAULT_FAKE_HTTP, 9, 32, tcp_context(DEFAULT_FAKE_HTTP))
        .expect("plan reordered multidisorder");

    assert!(plan.actions.is_empty());
    assert_eq!(
        plan.steps,
        vec![
            PlannedStep {
                kind: TcpChainStepKind::MultiDisorder,
                start: 0,
                end: markers.host_start as i64,
                source_send_step_index: Some(1)
            },
            PlannedStep {
                kind: TcpChainStepKind::MultiDisorder,
                start: markers.host_start as i64,
                end: midsld,
                source_send_step_index: Some(0)
            },
            PlannedStep {
                kind: TcpChainStepKind::MultiDisorder,
                start: midsld,
                end: plan.tampered.len() as i64,
                source_send_step_index: None
            },
        ]
    );
}

#[test]
fn plan_tcp_multidisorder_requires_three_non_empty_segments() {
    let payload = b"abcdef";
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![
        TcpChainStep::new(TcpChainStepKind::MultiDisorder, OffsetExpr::absolute(0)),
        TcpChainStep::new(TcpChainStepKind::MultiDisorder, OffsetExpr::absolute(3)),
    ];

    assert!(plan_tcp(&group, payload, 1, 64, tcp_context(payload)).is_err());
}

#[test]
fn plan_tcp_group_activation_filter_can_disable_desync() {
    let mut group = DesyncGroup::new(0);
    group.set_activation_filter(ActivationFilter {
        round: Some(NumericRange::new(2, 4)),
        payload_size: None,
        stream_bytes: None,
        ..Default::default()
    });
    group.actions.tcp_chain = vec![TcpChainStep::new(TcpChainStepKind::Split, split_expr(5))];
    let payload = b"hello world";

    let plan = plan_tcp(&group, payload, 7, 64, tcp_context(payload)).expect("plan tcp");

    assert!(plan.steps.is_empty());
    assert_eq!(plan.tampered, payload);
    assert_eq!(plan.actions, vec![DesyncAction::Write(payload.to_vec())]);
}

#[test]
fn plan_tcp_applies_extended_http_parser_evasions_only_to_http_requests() {
    let mut group = DesyncGroup::new(0);
    group.actions.mod_http = MH_UNIXEOL | MH_METHODEOL;
    group.actions.tcp_chain = vec![TcpChainStep::new(TcpChainStepKind::Split, split_expr(5))];
    let payload = b"GET / HTTP/1.1\r\nHost: example.com\r\nUser-Agent: agent\r\n\r\n";

    let plan = plan_tcp(&group, payload, 7, 64, tcp_context(payload)).expect("plan tcp");
    let output = std::str::from_utf8(&plan.tampered).expect("tampered http");

    assert!(output.starts_with("\r\nGET / HTTP/1.1\n"));
    assert!(output.contains("\nUser-Agent: agent  \n\n"));
}

#[test]
fn plan_tcp_http_parser_evasion_fallback_keeps_payload_when_mutation_cannot_apply() {
    let mut group = DesyncGroup::new(0);
    group.actions.mod_http = MH_UNIXEOL | MH_METHODEOL;
    group.actions.tcp_chain = vec![TcpChainStep::new(TcpChainStepKind::Split, split_expr(5))];
    let payload = b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n";

    let plan = plan_tcp(&group, payload, 7, 64, tcp_context(payload)).expect("plan tcp");

    assert_eq!(plan.tampered, payload);
}

#[test]
fn plan_tcp_ignores_http_parser_evasions_for_non_http_payloads() {
    let mut group = DesyncGroup::new(0);
    group.actions.mod_http = MH_UNIXEOL | MH_METHODEOL;
    group.actions.tcp_chain = vec![TcpChainStep::new(TcpChainStepKind::Split, split_expr(5))];
    let payload = b"\x16\x03\x01\x00\x10not-http-payload";

    let plan = plan_tcp(&group, payload, 7, 64, tcp_context(payload)).expect("plan tcp");

    assert_eq!(plan.tampered, payload);
    assert_eq!(
        plan.actions,
        vec![
            DesyncAction::Write(payload[..5].to_vec()),
            DesyncAction::AwaitWritable,
            DesyncAction::Write(payload[5..].to_vec()),
        ]
    );
}

#[test]
fn plan_tcp_step_activation_filter_skips_tls_prelude_only() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![
        TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::marker(OffsetBase::ExtLen, 0)).with_activation_filter(
            Some(ActivationFilter {
                round: Some(NumericRange::new(2, 3)),
                payload_size: None,
                stream_bytes: None,
                ..Default::default()
            }),
        ),
        TcpChainStep::new(TcpChainStepKind::Split, split_expr(4)),
    ];

    let plan = plan_tcp(&group, DEFAULT_FAKE_TLS, 7, 64, tcp_context(DEFAULT_FAKE_TLS)).expect("plan tcp");

    assert_eq!(
        plan.steps,
        vec![PlannedStep { kind: TcpChainStepKind::Split, start: 0, end: 4, source_send_step_index: Some(0) }]
    );
    assert_eq!(plan.tampered, DEFAULT_FAKE_TLS);
}

#[test]
fn plan_tcp_step_activation_filter_matches_negotiated_tcp_timestamp_state() {
    let payload = b"hello world";
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![
        TcpChainStep::new(TcpChainStepKind::Split, split_expr(4))
            .with_activation_filter(Some(ActivationFilter { tcp_has_timestamp: Some(true), ..Default::default() })),
    ];
    let mut context = tcp_context(payload);

    context.tcp_state.has_timestamp = Some(true);
    let matched = plan_tcp(&group, payload, 7, 64, context).expect("plan with tcp timestamps");
    assert_eq!(
        matched.steps,
        vec![PlannedStep { kind: TcpChainStepKind::Split, start: 0, end: 4, source_send_step_index: Some(0) }]
    );

    context.tcp_state.has_timestamp = Some(false);
    let skipped = plan_tcp(&group, payload, 7, 64, context).expect("plan without tcp timestamps");
    assert!(skipped.steps.is_empty());
}

#[test]
fn plan_tcp_step_activation_filter_matches_ech_payload_state() {
    let payload = rust_packet_seeds::tls_client_hello_ech();
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![
        TcpChainStep::new(TcpChainStepKind::Split, split_expr(8))
            .with_activation_filter(Some(ActivationFilter { tcp_has_ech: Some(true), ..Default::default() })),
    ];
    let mut context = tcp_context(&payload);

    context.tcp_state.has_ech = Some(true);
    let matched = plan_tcp(&group, &payload, 7, 64, context).expect("plan with ech");
    assert_eq!(
        matched.steps,
        vec![PlannedStep { kind: TcpChainStepKind::Split, start: 0, end: 8, source_send_step_index: Some(0) }]
    );

    context.tcp_state.has_ech = Some(false);
    let skipped = plan_tcp(&group, &payload, 7, 64, context).expect("plan without ech");
    assert!(skipped.steps.is_empty());
}

#[test]
fn plan_tcp_step_activation_filter_uses_window_and_mss_thresholds() {
    let payload = b"hello world";
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![TcpChainStep::new(TcpChainStepKind::Split, split_expr(5)).with_activation_filter(
        Some(ActivationFilter { tcp_window_below: Some(4096), tcp_mss_below: Some(1400), ..Default::default() }),
    )];
    let mut context = tcp_context(payload);

    context.tcp_state.window_size = Some(2048);
    context.tcp_state.mss = Some(1200);
    let matched = plan_tcp(&group, payload, 7, 64, context).expect("plan below thresholds");
    assert_eq!(
        matched.steps,
        vec![PlannedStep { kind: TcpChainStepKind::Split, start: 0, end: 5, source_send_step_index: Some(0) }]
    );

    context.tcp_state.window_size = Some(8192);
    let skipped_window = plan_tcp(&group, payload, 7, 64, context).expect("plan above window threshold");
    assert!(skipped_window.steps.is_empty());

    context.tcp_state.window_size = Some(2048);
    context.tcp_state.mss = None;
    let skipped_mss = plan_tcp(&group, payload, 7, 64, context).expect("plan with unknown mss");
    assert!(skipped_mss.steps.is_empty());
}

#[test]
fn plan_tcp_rejects_tlsrec_after_send_step() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![
        TcpChainStep::new(TcpChainStepKind::Split, split_expr(2)),
        TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::marker(OffsetBase::ExtLen, 0)),
    ];

    assert!(plan_tcp(&group, DEFAULT_FAKE_TLS, 7, 64, tcp_context(DEFAULT_FAKE_TLS)).is_err());
}

#[test]
fn plan_tcp_supports_mixed_tls_preludes_before_send_steps() {
    let fake = complete_fake_tls();
    let payload_len = fake.as_slice().len() - 5;
    let marker = (payload_len - 96) as i64;
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![
        TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::marker(OffsetBase::ExtLen, 0)),
        tlsrandrec_step(marker, 3, 32, 32),
        TcpChainStep::new(TcpChainStepKind::Split, split_expr(4)),
    ];

    let plan = plan_tcp(&group, fake.as_slice(), 7, 64, tcp_context(fake.as_slice())).expect("mixed tls preludes");

    assert_eq!(
        plan.steps,
        vec![PlannedStep { kind: TcpChainStepKind::Split, start: 0, end: 4, source_send_step_index: Some(0) }]
    );
    assert_eq!(tls_record_lengths(&plan.tampered), vec![payload_len - 96, 32, 32, 32]);
}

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
fn plan_tcp_hostfake_emits_fake_real_fake_sequence_for_http_host() {
    let payload = b"GET / HTTP/1.1\r\nHost: sub.example.com\r\n\r\n";
    let markers = http_marker_info(payload).expect("http markers");
    let mut group = DesyncGroup::new(0);
    group.actions.ttl = Some(9);
    group.actions.tcp_chain = vec![
        TcpChainStep::new(TcpChainStepKind::HostFake, OffsetExpr::marker(OffsetBase::PayloadEnd, 0))
            .with_midhost_offset(Some(OffsetExpr::marker(OffsetBase::MidSld, 0)))
            .with_fake_host_template(Some("googlevideo.com".to_string())),
    ];

    let plan = plan_tcp(&group, payload, 23, 32, tcp_context(payload)).expect("plan hostfake");

    assert_eq!(
        plan.steps,
        vec![PlannedStep {
            kind: TcpChainStepKind::HostFake,
            start: 0,
            end: payload.len() as i64,
            source_send_step_index: Some(0)
        }]
    );
    assert_eq!(
        plan.actions,
        vec![
            DesyncAction::Write(payload[..markers.host_start].to_vec()),
            DesyncAction::AwaitWritable,
            DesyncAction::SetTtl(9),
            DesyncAction::Write(build_hostfake_bytes(
                &payload[markers.host_start..markers.host_end],
                Some("googlevideo.com"),
                23,
                false,
            )),
            DesyncAction::AwaitWritable,
            DesyncAction::RestoreDefaultTtl,
            DesyncAction::SetTtl(32),
            DesyncAction::Write(payload[markers.host_start..markers.host_start + 7].to_vec()),
            DesyncAction::AwaitWritable,
            DesyncAction::Write(payload[markers.host_start + 7..markers.host_end].to_vec()),
            DesyncAction::AwaitWritable,
            DesyncAction::SetTtl(9),
            DesyncAction::Write(build_hostfake_bytes(
                &payload[markers.host_start..markers.host_end],
                Some("googlevideo.com"),
                23,
                false,
            )),
            DesyncAction::AwaitWritable,
            DesyncAction::RestoreDefaultTtl,
            DesyncAction::SetTtl(32),
            DesyncAction::Write(payload[markers.host_end..].to_vec()),
            DesyncAction::AwaitWritable,
        ]
    );
}

#[test]
fn plan_tcp_hostfake_resolves_fragmented_tls_host_after_tlsrec_prelude() {
    let mut group = DesyncGroup::new(0);
    group.actions.ttl = Some(9);
    group.actions.tcp_chain = vec![
        TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::marker(OffsetBase::MidSld, 0)),
        TcpChainStep::new(TcpChainStepKind::HostFake, OffsetExpr::marker(OffsetBase::PayloadEnd, 0))
            .with_midhost_offset(Some(OffsetExpr::marker(OffsetBase::MidSld, 0)))
            .with_fake_host_template(Some("googlevideo.com".to_string())),
    ];

    let tampered = apply_tls_prelude_steps(
        &group,
        &group.actions.tcp_chain[..1],
        DEFAULT_FAKE_TLS,
        23,
        tcp_context(DEFAULT_FAKE_TLS),
    )
    .expect("tampered tlsrec payload");
    let step = &group.actions.tcp_chain[1];
    let span =
        resolve_hostfake_span(step, &tampered.bytes, 0, tampered.bytes.len(), 23).expect("resolve fragmented hostfake");
    let fake_host = build_hostfake_region_bytes(&tampered.bytes, span, Some("googlevideo.com"), 23, false)
        .expect("fragmented fake hostname");

    let plan = plan_tcp(&group, DEFAULT_FAKE_TLS, 23, 32, tcp_context(DEFAULT_FAKE_TLS)).expect("plan tls hostfake");

    assert_eq!(
        plan.steps,
        vec![PlannedStep {
            kind: TcpChainStepKind::HostFake,
            start: 0,
            end: tampered.bytes.len() as i64,
            source_send_step_index: Some(0)
        }]
    );
    assert_eq!(plan.tampered, tampered.bytes);
    assert_eq!(
        plan.actions,
        vec![
            DesyncAction::Write(tampered.bytes[..span.host_start].to_vec()),
            DesyncAction::AwaitWritable,
            DesyncAction::SetTtl(9),
            DesyncAction::Write(fake_host.clone()),
            DesyncAction::AwaitWritable,
            DesyncAction::RestoreDefaultTtl,
            DesyncAction::SetTtl(32),
            DesyncAction::Write(tampered.bytes[span.host_start..span.midhost.expect("midhost")].to_vec()),
            DesyncAction::AwaitWritable,
            DesyncAction::Write(tampered.bytes[span.midhost.expect("midhost")..span.host_end].to_vec()),
            DesyncAction::AwaitWritable,
            DesyncAction::SetTtl(9),
            DesyncAction::Write(fake_host),
            DesyncAction::AwaitWritable,
            DesyncAction::RestoreDefaultTtl,
            DesyncAction::SetTtl(32),
            DesyncAction::Write(tampered.bytes[span.host_end..].to_vec()),
            DesyncAction::AwaitWritable,
        ]
    );
}

#[test]
fn hostfake_degrades_to_split_when_step_ends_before_endhost() {
    let payload = b"GET / HTTP/1.1\r\nHost: sub.example.com\r\n\r\n";
    let markers = http_marker_info(payload).expect("http markers");
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain =
        vec![TcpChainStep::new(TcpChainStepKind::HostFake, OffsetExpr::marker(OffsetBase::Host, 0))];

    let plan = plan_tcp(&group, payload, 9, 32, tcp_context(payload)).expect("plan degraded hostfake");

    assert_eq!(
        plan.steps,
        vec![PlannedStep {
            kind: TcpChainStepKind::Split,
            start: 0,
            end: markers.host_start as i64,
            source_send_step_index: Some(0)
        }]
    );
    assert_eq!(
        plan.actions,
        vec![
            DesyncAction::Write(payload[..markers.host_start].to_vec()),
            DesyncAction::AwaitWritable,
            DesyncAction::Write(payload[markers.host_start..].to_vec()),
        ]
    );
}

#[test]
fn unresolved_markers_fail_planning_safely() {
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain.push(TcpChainStep::new(TcpChainStepKind::Split, OffsetExpr::tls_host(0)));

    let payload = b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n";
    assert!(plan_tcp(&group, payload, 7, 64, tcp_context(payload)).is_err());
}

#[test]
fn plan_tcp_emits_delay_action_when_inter_segment_delay_set() {
    let payload = b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n";
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![
        TcpChainStep::new(TcpChainStepKind::Split, OffsetExpr::marker(OffsetBase::Host, 0))
            .with_inter_segment_delay_ms(50),
    ];

    let plan = plan_tcp(&group, payload, 7, 0, tcp_context(payload)).expect("plan with delay");
    assert!(plan.actions.iter().any(|a| matches!(a, DesyncAction::Delay(50))), "expected Delay(50) action in plan");
}

#[test]
fn plan_tcp_no_delay_when_inter_segment_delay_zero() {
    let payload = b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n";
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![TcpChainStep::new(TcpChainStepKind::Split, OffsetExpr::marker(OffsetBase::Host, 0))];

    let plan = plan_tcp(&group, payload, 7, 0, tcp_context(payload)).expect("plan no delay");
    assert!(
        !plan.actions.iter().any(|a| matches!(a, DesyncAction::Delay(_))),
        "no Delay action expected when inter_segment_delay_ms is 0"
    );
}

#[test]
fn plan_tcp_delay_capped_at_500ms() {
    let payload = b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n";
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain = vec![
        TcpChainStep::new(TcpChainStepKind::Split, OffsetExpr::marker(OffsetBase::Host, 0))
            .with_inter_segment_delay_ms(1000),
    ];

    let plan = plan_tcp(&group, payload, 7, 0, tcp_context(payload)).expect("plan capped delay");
    assert!(
        plan.actions.iter().any(|a| matches!(a, DesyncAction::Delay(500))),
        "expected Delay(500) action (capped from 1000)"
    );
}

#[test]
fn plan_tcp_http_mutation_does_not_change_later_body_chunks() {
    let mut group = DesyncGroup::new(0);
    group.actions.mod_http = ripdpi_packets::MH_DMIX | ripdpi_packets::MH_HOSTPAD;
    let payload = b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n";
    let mut context = tcp_context(payload);
    context.stream_start = 100;
    context.stream_end += 100;
    let plan = plan_tcp(&group, payload, 7, 64, context).unwrap();
    assert_eq!(plan.tampered, payload);
    assert_eq!(plan.actions, vec![DesyncAction::Write(payload.to_vec())]);
}

#[test]
fn plan_tcp_http_mutation_waits_for_a_complete_initial_head() {
    let mut group = DesyncGroup::new(0);
    group.actions.mod_http = ripdpi_packets::MH_DMIX;
    let payload = b"GET / HTTP/1.1\r\nHost: example.com\r\n";
    let plan = plan_tcp(&group, payload, 7, 64, tcp_context(payload)).unwrap();
    assert_eq!(plan.tampered, payload);
}

#[test]
fn generic_tcp_strategy_keeps_the_urgent_action_and_original_prefix() {
    use ripdpi_strategy_trait::{
        Capabilities, ConnectionState, DesyncAction as StrategyAction, DesyncPlan as StrategyPlan, DesyncStrategy,
        Dissect, FlowDirection, FlowId, StrategyContext,
    };

    let mut group = DesyncGroup::new(0);
    group.actions.oob_data = Some(b'!');
    group.actions.tcp_chain.push(TcpChainStep::new(TcpChainStepKind::Oob, split_expr(2)));
    let payload = b"abcdef";
    let strategy = TcpDesyncStrategy::new(&group, 0, 64, tcp_context(payload));
    let (dissect, conn, caps) = (Dissect::default(), ConnectionState::default(), Capabilities::default());
    let ctx = StrategyContext {
        dissect: &dissect,
        conn: &conn,
        caps: &caps,
        flow_id: FlowId(1),
        payload,
        direction: FlowDirection::default(),
    };
    let mut plan = StrategyPlan::default();

    DesyncStrategy::plan(&strategy, &ctx, &mut plan).expect("generic urgent plan");

    assert_eq!(plan.actions[0], StrategyAction::WriteUrgent { prefix: b"ab".to_vec(), urgent_byte: b'!' });
    assert!(!plan.actions.iter().any(|action| matches!(action, StrategyAction::Write(bytes) if bytes.contains(&b'!'))));
}

#[test]
fn plan_tcp_seqovl_preserves_configured_tcp_flags() {
    let flags = ripdpi_config::TcpFlagOverrides {
        set: Some(ripdpi_config::TCP_FLAG_ECE),
        unset: Some(ripdpi_config::TCP_FLAG_PSH),
    };
    let mut group = DesyncGroup::new(0);
    group.actions.tcp_chain.push(seqovl_step(2).with_seq_overlap_payload(TcpSeqOverlapPayload {
        overlap_size: 4,
        fake_mode: ripdpi_config::SeqOverlapFakeMode::Profile,
        fake_flags: flags,
    }));
    let plan = plan_tcp(&group, b"ABCD", 7, 64, tcp_context(b"ABCD")).expect("plan overlap");
    let DesyncAction::WriteSeqOverlap { flags: actual, .. } = &plan.actions[0] else {
        panic!("expected overlap action");
    };
    assert_eq!(*actual, flags);
}

#[test]
fn plan_tcp_ipfrag2_boundary_offsets_use_one_full_plain_write() {
    let payload = b"hello world";
    for offset in [0, payload.len() as i64, payload.len() as i64 + 1] {
        let mut group = DesyncGroup::new(0);
        group.actions.tcp_chain.push(TcpChainStep::new(TcpChainStepKind::IpFrag2, split_expr(offset)));
        let plan = plan_tcp(&group, payload, 7, 64, tcp_context(payload)).expect("boundary plan");
        assert_eq!(plan.actions, vec![DesyncAction::Write(payload.to_vec())]);
        assert_eq!(
            plan.steps,
            vec![PlannedStep {
                kind: TcpChainStepKind::Split,
                start: 0,
                end: payload.len() as i64,
                source_send_step_index: Some(0)
            }]
        );
    }
}
