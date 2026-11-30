use std::io;
use std::net::{SocketAddr, TcpStream, UdpSocket};

use crate::types::{
    FakeTcpOptions, IpFragmentationCapabilities, OrderedTcpSegment, TcpFlagOverrides, TcpPayloadSegment, TcpStageWait,
};

#[allow(clippy::too_many_arguments)]
#[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
pub fn send_fake_rst(
    stream: &TcpStream,
    default_ttl: u8,
    protect_path: Option<&str>,
    flags: TcpFlagOverrides,
    ipv4_identification: Option<u16>,
) -> io::Result<()> {
    crate::linux::send_fake_rst(stream, default_ttl, protect_path, flags, ipv4_identification)
        .map_err(|error| crate::fragmentation::fragment_send_error(error, false))
}

#[allow(clippy::too_many_arguments)]
#[cfg(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))))]
pub fn send_fake_rst(
    _stream: &TcpStream,
    _default_ttl: u8,
    _protect_path: Option<&str>,
    _flags: TcpFlagOverrides,
    _ipv4_identification: Option<u16>,
) -> io::Result<()> {
    crate::unsupported().map_err(|error| crate::fragmentation::fragment_send_error(error, false))
}

#[allow(clippy::too_many_arguments)]
#[cfg(any(target_os = "linux", target_os = "android"))]
pub fn send_fake_tcp(
    stream: &TcpStream,
    original_prefix: &[u8],
    fake_prefix: &[u8],
    ttl: u8,
    md5sig: bool,
    default_ttl: u8,
    options: FakeTcpOptions<'_>,
    wait: TcpStageWait,
) -> io::Result<()> {
    crate::linux::send_fake_tcp(stream, original_prefix, fake_prefix, ttl, md5sig, default_ttl, options, wait)
}

#[allow(clippy::too_many_arguments)]
#[cfg(not(any(target_os = "linux", target_os = "android")))]
pub fn send_fake_tcp(
    _stream: &TcpStream,
    _original_prefix: &[u8],
    _fake_prefix: &[u8],
    _ttl: u8,
    _md5sig: bool,
    _default_ttl: u8,
    _options: FakeTcpOptions<'_>,
    _wait: TcpStageWait,
) -> io::Result<()> {
    crate::unsupported()
}

#[allow(clippy::too_many_arguments)]
#[cfg(any(target_os = "linux", target_os = "android"))]
pub fn send_flagged_tcp_payload(
    stream: &TcpStream,
    payload: &[u8],
    default_ttl: u8,
    protect_path: Option<&str>,
    md5sig: bool,
    flags: TcpFlagOverrides,
    ipv4_identification: Option<u16>,
) -> io::Result<()> {
    use std::io::Write;

    if payload.is_empty() {
        return Ok(());
    }
    if flags.is_empty() {
        return (&*stream).write_all(payload);
    }

    #[cfg(feature = "privileged-packets")]
    {
        crate::linux::send_flagged_tcp_payload(
            stream,
            payload,
            default_ttl,
            protect_path,
            md5sig,
            flags,
            ipv4_identification,
        )
    }
    #[cfg(not(feature = "privileged-packets"))]
    {
        let _ = (default_ttl, protect_path, md5sig, ipv4_identification);
        crate::unsupported()
    }
}

#[allow(clippy::too_many_arguments)]
#[cfg(not(any(target_os = "linux", target_os = "android")))]
pub fn send_flagged_tcp_payload(
    _stream: &TcpStream,
    _payload: &[u8],
    _default_ttl: u8,
    _protect_path: Option<&str>,
    _md5sig: bool,
    _flags: TcpFlagOverrides,
    _ipv4_identification: Option<u16>,
) -> io::Result<()> {
    crate::unsupported()
}

#[allow(clippy::too_many_arguments)]
#[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
pub fn send_seqovl_tcp(
    stream: &TcpStream,
    real_chunk: &[u8],
    fake_prefix: &[u8],
    default_ttl: u8,
    protect_path: Option<&str>,
    md5sig: bool,
    flags: TcpFlagOverrides,
    ipv4_identification: Option<u16>,
) -> io::Result<()> {
    crate::linux::send_seqovl_tcp(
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

#[allow(clippy::too_many_arguments)]
#[cfg(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))))]
pub fn send_seqovl_tcp(
    _stream: &TcpStream,
    _real_chunk: &[u8],
    _fake_prefix: &[u8],
    _default_ttl: u8,
    _protect_path: Option<&str>,
    _md5sig: bool,
    _flags: TcpFlagOverrides,
    _ipv4_identification: Option<u16>,
) -> io::Result<()> {
    crate::unsupported()
}

#[allow(clippy::too_many_arguments)]
#[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
pub fn send_multi_disorder_tcp(
    stream: &TcpStream,
    payload: &[u8],
    segments: &[TcpPayloadSegment],
    default_ttl: u8,
    protect_path: Option<&str>,
    inter_segment_delay_ms: u32,
    md5sig: bool,
    flags: TcpFlagOverrides,
    ipv4_identifications: &[u16],
) -> io::Result<()> {
    crate::linux::send_multi_disorder_tcp(
        stream,
        payload,
        segments,
        default_ttl,
        protect_path,
        inter_segment_delay_ms,
        md5sig,
        flags,
        ipv4_identifications,
    )
}

#[allow(clippy::too_many_arguments)]
#[cfg(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))))]
pub fn send_multi_disorder_tcp(
    _stream: &TcpStream,
    _payload: &[u8],
    _segments: &[TcpPayloadSegment],
    _default_ttl: u8,
    _protect_path: Option<&str>,
    _inter_segment_delay_ms: u32,
    _md5sig: bool,
    _flags: TcpFlagOverrides,
    _ipv4_identifications: &[u16],
) -> io::Result<()> {
    crate::unsupported()
}

#[allow(clippy::too_many_arguments)]
#[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
pub fn send_ordered_tcp_segments(
    stream: &TcpStream,
    segments: &[OrderedTcpSegment<'_>],
    original_payload_len: usize,
    default_ttl: u8,
    protect_path: Option<&str>,
    md5sig: bool,
    timestamp_delta_ticks: Option<i32>,
    ipv4_identifications: &[u16],
    wait: TcpStageWait,
) -> io::Result<()> {
    crate::linux::send_ordered_tcp_segments(
        stream,
        segments,
        original_payload_len,
        default_ttl,
        protect_path,
        md5sig,
        timestamp_delta_ticks,
        ipv4_identifications,
        wait,
    )
}

#[allow(clippy::too_many_arguments)]
#[cfg(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))))]
pub fn send_ordered_tcp_segments(
    _stream: &TcpStream,
    _segments: &[OrderedTcpSegment<'_>],
    _original_payload_len: usize,
    _default_ttl: u8,
    _protect_path: Option<&str>,
    _md5sig: bool,
    _timestamp_delta_ticks: Option<i32>,
    _ipv4_identifications: &[u16],
    _wait: TcpStageWait,
) -> io::Result<()> {
    crate::unsupported()
}

#[allow(clippy::too_many_arguments)]
#[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
pub fn send_ip_fragmented_tcp(
    stream: &TcpStream,
    payload: &[u8],
    split_offset: usize,
    default_ttl: u8,
    protect_path: Option<&str>,
    disorder: bool,
    ipv6_ext: ripdpi_ipfrag::Ipv6ExtHeaders,
    flags: TcpFlagOverrides,
    ipv4_identification: Option<u16>,
) -> io::Result<()> {
    crate::linux::send_ip_fragmented_tcp(
        stream,
        payload,
        split_offset,
        default_ttl,
        protect_path,
        disorder,
        ipv6_ext,
        flags,
        ipv4_identification,
    )
    .map_err(|error| crate::fragmentation::fragment_send_error(error, false))
}

#[allow(clippy::too_many_arguments)]
#[cfg(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))))]
pub fn send_ip_fragmented_tcp(
    _stream: &TcpStream,
    _payload: &[u8],
    _split_offset: usize,
    _default_ttl: u8,
    _protect_path: Option<&str>,
    _disorder: bool,
    _ipv6_ext: ripdpi_ipfrag::Ipv6ExtHeaders,
    _flags: TcpFlagOverrides,
    _ipv4_identification: Option<u16>,
) -> io::Result<()> {
    crate::unsupported().map_err(|error| crate::fragmentation::fragment_send_error(error, false))
}

#[allow(clippy::too_many_arguments)]
#[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
pub fn send_ip_fragmented_udp(
    upstream: &UdpSocket,
    target: SocketAddr,
    payload: &[u8],
    split_offset: usize,
    default_ttl: u8,
    protect_path: Option<&str>,
    disorder: bool,
    ipv6_ext: ripdpi_ipfrag::Ipv6ExtHeaders,
    ipv4_identification: Option<u16>,
) -> io::Result<()> {
    crate::linux::send_ip_fragmented_udp(
        upstream,
        target,
        payload,
        split_offset,
        default_ttl,
        protect_path,
        disorder,
        ipv6_ext,
        ipv4_identification,
    )
    .map_err(|error| crate::fragmentation::fragment_send_error(error, false))
}

#[allow(clippy::too_many_arguments)]
#[cfg(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))))]
pub fn send_ip_fragmented_udp(
    _upstream: &UdpSocket,
    _target: SocketAddr,
    _payload: &[u8],
    _split_offset: usize,
    _default_ttl: u8,
    _protect_path: Option<&str>,
    _disorder: bool,
    _ipv6_ext: ripdpi_ipfrag::Ipv6ExtHeaders,
    _ipv4_identification: Option<u16>,
) -> io::Result<()> {
    crate::unsupported().map_err(|error| crate::fragmentation::fragment_send_error(error, false))
}

#[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
pub fn probe_ip_fragmentation_capabilities(protect_path: Option<&str>) -> io::Result<IpFragmentationCapabilities> {
    crate::linux::probe_ip_fragmentation_capabilities(protect_path)
}

#[cfg(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))))]
pub fn probe_ip_fragmentation_capabilities(_protect_path: Option<&str>) -> io::Result<IpFragmentationCapabilities> {
    Ok(IpFragmentationCapabilities::default())
}

#[cfg(test)]
mod tests {
    #[cfg(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))))]
    use super::send_ip_fragmented_tcp;
    #[cfg(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))))]
    use crate::fragmentation::IpFragmentSendError;
    #[cfg(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))))]
    use std::io::Read;
    #[cfg(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))))]
    use std::net::{Shutdown, TcpListener, TcpStream};

    #[test]
    #[cfg(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))))]
    fn unsupported_udp_fragment_send_reports_pre_send_failure() {
        let socket = std::net::UdpSocket::bind("127.0.0.1:0").expect("UDP socket");
        let error = super::send_ip_fragmented_udp(
            &socket,
            "127.0.0.1:443".parse().expect("loopback target"),
            b"original payload",
            8,
            64,
            None,
            false,
            ripdpi_ipfrag::Ipv6ExtHeaders::default(),
            None,
        )
        .expect_err("raw UDP fragmentation unsupported on this host");
        let phase = error
            .get_ref()
            .and_then(|source| source.downcast_ref::<IpFragmentSendError>())
            .expect("explicit UDP fragment send phase");
        assert!(!phase.payload_commit_uncertain);
        assert_eq!(phase.source.kind(), std::io::ErrorKind::Unsupported);
    }

    #[test]
    #[cfg(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))))]
    fn unsupported_fragment_send_reports_pre_send_failure() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let client = TcpStream::connect(listener.local_addr().unwrap()).unwrap();
        let (mut server, _) = listener.accept().unwrap();
        let error = send_ip_fragmented_tcp(
            &client,
            b"original payload",
            5,
            64,
            None,
            false,
            ripdpi_ipfrag::Ipv6ExtHeaders::default(),
            crate::TcpFlagOverrides::default(),
            None,
        )
        .expect_err("raw fragmentation unsupported on this host");
        let phase = error
            .get_ref()
            .and_then(|source| source.downcast_ref::<IpFragmentSendError>())
            .expect("explicit fragment send phase");
        assert!(!phase.payload_commit_uncertain);
        assert_eq!(phase.source.kind(), std::io::ErrorKind::Unsupported);
        client.shutdown(Shutdown::Write).unwrap();
        let mut received = Vec::new();
        server.read_to_end(&mut received).unwrap();
        assert!(received.is_empty());
    }
}
