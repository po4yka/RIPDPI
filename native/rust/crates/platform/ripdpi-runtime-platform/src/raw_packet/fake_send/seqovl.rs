use std::io;
use std::net::TcpStream;

use ripdpi_packets::IpIdMode;

#[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
use super::{raw_path_ids, root_helper_dispatch};
use crate::TcpFlagOverrides;

#[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
pub fn send_seqovl_tcp_reserved(
    stream: &TcpStream,
    real_chunk: &[u8],
    fake_prefix: &[u8],
    default_ttl: u8,
    protect_path: Option<&str>,
    md5sig: bool,
    flags: TcpFlagOverrides,
    ipv4_identification: Option<u16>,
) -> io::Result<()> {
    if let Some(result) = root_helper_dispatch::send_seqovl_tcp(
        stream,
        real_chunk,
        fake_prefix,
        default_ttl,
        md5sig,
        flags,
        ipv4_identification,
    ) {
        return result;
    }
    ripdpi_privileged_ops::send_seqovl_tcp(
        stream,
        real_chunk,
        fake_prefix,
        default_ttl,
        protect_path,
        md5sig,
        flags,
        ipv4_identification,
    )
}

#[cfg(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))))]
pub fn send_seqovl_tcp_reserved(
    _stream: &TcpStream,
    _real_chunk: &[u8],
    _fake_prefix: &[u8],
    _default_ttl: u8,
    _protect_path: Option<&str>,
    _md5sig: bool,
    _flags: TcpFlagOverrides,
    _ipv4_identification: Option<u16>,
) -> io::Result<()> {
    Err(io::Error::new(io::ErrorKind::Unsupported, "operation is unavailable on this build or platform"))
}

#[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
pub fn send_seqovl_tcp(
    stream: &TcpStream,
    real_chunk: &[u8],
    fake_prefix: &[u8],
    default_ttl: u8,
    protect_path: Option<&str>,
    md5sig: bool,
    flags: TcpFlagOverrides,
    ip_id_mode: Option<IpIdMode>,
) -> io::Result<()> {
    let ipv4_identification = raw_path_ids::reserve_one_for_stream(stream, ip_id_mode)?;
    send_seqovl_tcp_reserved(
        stream,
        real_chunk,
        fake_prefix,
        default_ttl,
        protect_path,
        md5sig,
        flags,
        ipv4_identification,
    )
}

#[cfg(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))))]
pub fn send_seqovl_tcp(
    _stream: &TcpStream,
    _real_chunk: &[u8],
    _fake_prefix: &[u8],
    _default_ttl: u8,
    _protect_path: Option<&str>,
    _md5sig: bool,
    _flags: TcpFlagOverrides,
    _ip_id_mode: Option<IpIdMode>,
) -> io::Result<()> {
    Err(io::Error::new(io::ErrorKind::Unsupported, "operation is unavailable on this build or platform"))
}
