// Crate-local hardening per docs/rust-soundness-policy.md
// § "`MaybeUninit` correctness" — `ripdpi-privileged-ops` holds the
// workspace's only production `MaybeUninit<u8>` site
// (`experimental_tier3::linux::icmp_wrapped_udp` recv buffer) plus the
// broadest unsafe FFI/syscall surface in the workspace. Re-enabling the
// `undocumented_unsafe_blocks` and `multiple_unsafe_ops_per_block` lints
// crate-locally turns the documentation requirement into a build-time
// error so any future `MaybeUninit::assume_init*` or syscall unsafe
// block without a SAFETY comment fails the workspace build.
#![warn(clippy::undocumented_unsafe_blocks)]
#![warn(clippy::multiple_unsafe_ops_per_block)]

use std::io;
use std::os::fd::AsRawFd;

mod capabilities;
mod fragmentation;
mod raw_packet;
mod socket_options;
mod tcp_info;
mod tcp_repair;
mod ttl;
mod types;

pub mod experimental_tier3;
#[cfg(any(target_os = "linux", target_os = "android"))]
mod linux;

pub use capabilities::detect_default_ttl;
pub use experimental_tier3::{
    IcmpWrappedUdpRecvFilter, IcmpWrappedUdpRole, IcmpWrappedUdpSpec, ReceivedIcmpWrappedUdp, SynHideMarkerKind,
    SynHideTcpSpec, inherit_raw_route_mark, recv_icmp_wrapped_udp, send_icmp_wrapped_udp, send_raw_ip_packet,
    send_syn_hide_tcp,
};
pub use fragmentation::IpFragmentSendError;
pub use raw_packet::{
    probe_ip_fragmentation_capabilities, send_fake_rst, send_fake_tcp, send_flagged_tcp_payload,
    send_ip_fragmented_tcp, send_ip_fragmented_udp, send_multi_disorder_tcp, send_ordered_tcp_segments,
    send_seqovl_tcp,
};
pub use socket_options::{
    attach_drop_sack, attach_strip_timestamps, bind_udp_low_port, detach_drop_sack, enable_tcp_fastopen_connect,
    get_rcvbuf, get_tcp_window_clamp, original_dst, set_rcvbuf, set_tcp_md5sig, set_tcp_window_clamp, wait_tcp_stage,
};
pub use tcp_info::{
    tcp_ack_progress, tcp_activation_state, tcp_round_trip_time_ms, tcp_segment_hint, tcp_total_retransmissions,
};
pub use tcp_repair::swap_replacement_fd;
pub use ttl::{enable_recv_ttl, read_chunk_with_ttl, try_set_stream_ttl_with_outcome};
pub use types::{
    FakeTcpOptions, IpFragmentationCapabilities, OrderedTcpSegment, TcpAckProgress, TcpActivationState,
    TcpFlagOverrides, TcpPayloadSegment, TcpSendProgressError, TcpStageWait,
};

#[cfg(any(target_os = "linux", target_os = "android"))]
pub fn protect_socket<T: AsRawFd>(socket: &T, path: Option<&str>) -> io::Result<()> {
    if let Some(path) = path { crate::linux::protect_socket(socket, path) } else { Ok(()) }
}

#[cfg(not(any(target_os = "linux", target_os = "android")))]
pub fn protect_socket<T: AsRawFd>(_socket: &T, _path: Option<&str>) -> io::Result<()> {
    Ok(())
}

#[cfg(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))))]
fn unsupported() -> std::io::Result<()> {
    Err(std::io::Error::new(std::io::ErrorKind::Unsupported, "operation is unavailable on this build or platform"))
}
