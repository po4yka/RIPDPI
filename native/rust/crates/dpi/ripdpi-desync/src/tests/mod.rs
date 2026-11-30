mod client_hello_offsets;
mod dmap_ambiguity_probe;
mod fake;
mod fake_regressions;
mod first_flight_ir;
mod hostfake_tls;
mod offset;
mod phase11_goldens;
mod phase4_goldens;
mod plan_tcp;
mod plan_udp;
mod plan_udp_budget;
mod runtime_bounds;
mod tls_prelude;
mod tls_prelude_adaptive;
mod tls_prelude_multirecord;
mod udp_multi_initial;

#[allow(dead_code)]
mod rust_packet_seeds {
    include!(concat!(env!("CARGO_MANIFEST_DIR"), "/../../foundation/ripdpi-packets/tests/rust_packet_seeds.rs"));
}

use crate::fake::normalize_fake_tls_size;
use crate::offset::gen_offset;
use crate::tls_prelude::{apply_tls_prelude_steps, apply_tls_prelude_steps_to_fake};
use crate::*;
use ripdpi_config::{
    ActivationFilter, DesyncGroup, EntropyMode, FM_DUPSID, FM_ORIG, FM_PADENCAP, FM_RAND, FM_RNDSNI, NumericRange,
    OffsetBase, OffsetExpr, QuicFakeProfile, TcpChainStep, TcpChainStepKind, TcpSeqOverlapPayload,
    TcpTlsRandRecPayload, UdpChainStep, UdpChainStepKind,
};
use ripdpi_packets::{
    DEFAULT_FAKE_HTTP, DEFAULT_FAKE_TLS, HttpFakeProfile, IS_HTTP, IS_HTTPS, MH_METHODEOL, MH_UNIXEOL, OracleRng,
    QUIC_V2_VERSION, TlsFakeProfile, UdpFakeProfile, build_realistic_quic_initial, default_fake_quic_compat,
    entropy::popcount_per_byte, http_marker_info, parse_http, parse_quic_initial, parse_quic_initial_layout, parse_tls,
    second_level_domain_span, tls_marker_info, udp_fake_profile_bytes,
};

pub(super) fn split_expr(pos: i64) -> OffsetExpr {
    OffsetExpr::absolute(pos).with_repeat_skip(1, 0)
}

/// `DEFAULT_FAKE_TLS` declares a longer first record than it carries; this
/// copy declares the record length it actually holds.
pub(super) fn complete_fake_tls() -> Vec<u8> {
    let mut fake = DEFAULT_FAKE_TLS.to_vec();
    let record_len = (fake.len() - 5) as u16;
    fake[3..5].copy_from_slice(&record_len.to_be_bytes());
    fake
}

pub(super) fn tcp_context(payload: &[u8]) -> ActivationContext {
    ActivationContext {
        round: 1,
        payload_size: payload.len() as i64,
        stream_start: 0,
        stream_end: payload.len().saturating_sub(1) as i64,
        seqovl_supported: false,
        transport: ActivationTransport::Tcp,
        tcp_segment_hint: None,
        tcp_state: ActivationTcpState::default(),
        resolved_fake_ttl: None,
        adaptive: AdaptivePlannerHints::default(),
    }
}

pub(super) fn tlsrandrec_step(marker: i64, count: i32, min_size: i32, max_size: i32) -> TcpChainStep {
    TcpChainStep::new(TcpChainStepKind::TlsRandRec, OffsetExpr::absolute(marker)).with_tls_randrec_payload(
        TcpTlsRandRecPayload { fragment_count: count, min_fragment_size: min_size, max_fragment_size: max_size },
    )
}
