//! TCP introspection and retransmit-capability detection.
//!
//! Segment hints, activation state, round-trip time, and retransmission
//! counts. Each is a thin `#[cfg]`-split wrapper over `ripdpi-privileged-ops`;
//! non-Linux targets return `None`.

use std::io;
use std::net::TcpStream;
use std::os::fd::AsRawFd;

use ripdpi_packets::TcpSegmentHint;

pub use crate::raw_packet::retransmit::{seqovl_supported, supports_fake_retransmit};
pub use ripdpi_privileged_ops::{TcpAckProgress, TcpActivationState, TcpStageWait};

#[cfg(any(target_os = "linux", target_os = "android"))]
pub fn tcp_segment_hint(stream: &TcpStream) -> io::Result<Option<TcpSegmentHint>> {
    ripdpi_privileged_ops::tcp_segment_hint(stream)
}

#[cfg(not(any(target_os = "linux", target_os = "android")))]
pub fn tcp_segment_hint(_stream: &TcpStream) -> io::Result<Option<TcpSegmentHint>> {
    Ok(None)
}

#[cfg(any(target_os = "linux", target_os = "android"))]
pub fn tcp_activation_state(stream: &TcpStream) -> io::Result<Option<TcpActivationState>> {
    ripdpi_privileged_ops::tcp_activation_state(stream)
}

#[cfg(not(any(target_os = "linux", target_os = "android")))]
pub fn tcp_activation_state(_stream: &TcpStream) -> io::Result<Option<TcpActivationState>> {
    Ok(None)
}

#[cfg(any(target_os = "linux", target_os = "android"))]
pub fn tcp_round_trip_time_ms(stream: &TcpStream) -> io::Result<Option<u64>> {
    ripdpi_privileged_ops::tcp_round_trip_time_ms(stream)
}

#[cfg(not(any(target_os = "linux", target_os = "android")))]
pub fn tcp_round_trip_time_ms(_stream: &TcpStream) -> io::Result<Option<u64>> {
    Ok(None)
}

#[cfg(any(target_os = "linux", target_os = "android"))]
pub fn tcp_total_retransmissions<T: AsRawFd>(socket: &T) -> io::Result<Option<u32>> {
    ripdpi_privileged_ops::tcp_total_retransmissions(socket)
}

#[cfg(not(any(target_os = "linux", target_os = "android")))]
pub fn tcp_total_retransmissions<T: AsRawFd>(_socket: &T) -> io::Result<Option<u32>> {
    Ok(None)
}

#[cfg(any(target_os = "linux", target_os = "android"))]
pub fn tcp_ack_progress<T: AsRawFd>(socket: &T) -> io::Result<Option<TcpAckProgress>> {
    ripdpi_privileged_ops::tcp_ack_progress(socket)
}

#[cfg(not(any(target_os = "linux", target_os = "android")))]
pub fn tcp_ack_progress<T: AsRawFd>(_socket: &T) -> io::Result<Option<TcpAckProgress>> {
    Ok(None)
}
