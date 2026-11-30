// Adaptive runtime glue.
//
// Policy-heavy learning and capability decisions live behind
// `ripdpi-runtime-decision-ports`. This module keeps the proxy-runtime-facing
// facade stable for transport code while splitting lock access, evolver
// fallback, and telemetry adaptation into focused implementation modules.

mod direct_path;
mod fake_ttl;
mod hints;
pub(in crate::runtime) mod retry;

pub(in crate::runtime) use direct_path::{
    emit_due_direct_path_learning_timeouts, note_direct_path_all_ips_failed, note_direct_path_quic_success,
    note_direct_path_tcp_success, note_direct_path_tls_post_client_hello_failure, note_direct_path_transport_attempt,
    note_direct_path_udp_failure, now_millis,
};
pub(in crate::runtime) use fake_ttl::{
    note_adaptive_fake_ttl_failure, note_adaptive_fake_ttl_success, note_server_ttl_for_route,
};
pub(in crate::runtime) use hints::{
    note_adaptive_tcp_failure, note_adaptive_tcp_success, note_adaptive_udp_failure, note_adaptive_udp_success,
};
