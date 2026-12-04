#![cfg_attr(all(test, feature = "loom"), allow(dead_code, unused_imports))]
#![warn(clippy::undocumented_unsafe_blocks)]
#![warn(clippy::multiple_unsafe_ops_per_block)]

mod config;
mod pcap;
mod session;
mod telemetry;

pub use session::{
    SessionError, TunnelSessionId, adopt_pcap_dest_fd, create_session, destroy_session, pcap_list_captures,
    pcap_redact, pcap_start, pcap_stop, session_forwarding_evidence_json, session_icmp_ingress_packets, session_stats,
    session_telemetry_json, start_session, stop_session,
};
