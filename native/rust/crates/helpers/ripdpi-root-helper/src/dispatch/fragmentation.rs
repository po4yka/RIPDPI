use std::net::{TcpStream, UdpSocket};
use std::os::fd::{AsRawFd, OwnedFd};

use ripdpi_privileged_ops as platform;
use ripdpi_root_helper_protocol::{HelperResponse, IpFragTcpParams, IpFragUdpParams};
use tracing::{debug, error};

use super::fragment_error::fragment_error_response;

pub(super) fn handle_send_ip_fragmented_tcp(
    stream: TcpStream,
    params: IpFragTcpParams,
) -> (HelperResponse, Option<OwnedFd>) {
    debug!(fd = stream.as_raw_fd(), split = params.split_offset, "send_ip_fragmented_tcp");
    match platform::send_ip_fragmented_tcp(
        &stream,
        &params.payload,
        params.split_offset,
        params.default_ttl,
        None,
        params.disorder,
        ripdpi_ipfrag::Ipv6ExtHeaders {
            hop_by_hop: params.ipv6_hop_by_hop,
            dest_opt: params.ipv6_dest_opt,
            dest_opt_fragmentable: params.ipv6_dest_opt_fragmentable,
            routing: params.ipv6_routing,
            second_frag_next_override: params.ipv6_second_frag_next_override,
        },
        platform::TcpFlagOverrides { set: params.tcp_flags_set, unset: params.tcp_flags_unset },
        params.ipv4_identification,
    ) {
        Ok(()) => (HelperResponse::success(serde_json::Value::Null), Some(OwnedFd::from(stream))),
        Err(e) => {
            // Drop `stream` to close the socket exactly once on the error path.
            error!(%e, "send_ip_fragmented_tcp failed");
            (fragment_error_response(e), None)
        }
    }
}

pub(super) fn handle_send_ip_fragmented_udp(
    socket: UdpSocket,
    params: IpFragUdpParams,
) -> (HelperResponse, Option<OwnedFd>) {
    debug!(fd = socket.as_raw_fd(), split = params.split_offset, "send_ip_fragmented_udp");

    let target: std::net::SocketAddr = match params.target_addr.parse() {
        Ok(addr) => addr,
        Err(e) => return (HelperResponse::error(format!("invalid target_addr: {e}")), None),
    };

    match platform::send_ip_fragmented_udp(
        &socket,
        target,
        &params.payload,
        params.split_offset,
        params.default_ttl,
        None,
        params.disorder,
        ripdpi_ipfrag::Ipv6ExtHeaders {
            hop_by_hop: params.ipv6_hop_by_hop,
            dest_opt: params.ipv6_dest_opt,
            dest_opt_fragmentable: params.ipv6_dest_opt_fragmentable,
            routing: params.ipv6_routing,
            second_frag_next_override: params.ipv6_second_frag_next_override,
        },
        params.ipv4_identification,
    ) {
        Ok(()) => {
            // Drop `socket` to close the descriptor exactly once.
            (HelperResponse::success(serde_json::Value::Null), None)
        }
        Err(e) => {
            // Drop `socket` to close the descriptor exactly once on error.
            error!(%e, "send_ip_fragmented_udp failed");
            (fragment_error_response(e), None)
        }
    }
}

#[cfg(test)]
mod tests {
    use std::net::UdpSocket;
    use std::os::fd::OwnedFd;

    use ripdpi_root_helper_protocol::{CMD_SEND_IP_FRAGMENTED_UDP, HelperRequest, IpFragUdpParams, PROTOCOL_VERSION};

    use super::handle_send_ip_fragmented_udp;

    #[test]
    fn invalid_udp_split_reports_pre_send_failure_and_closes_descriptor() {
        let socket = UdpSocket::bind("127.0.0.1:0").expect("UDP socket");
        let source = socket.local_addr().expect("source address");
        let params = IpFragUdpParams {
            target_addr: "127.0.0.1:443".to_owned(),
            payload: vec![0; 1200],
            split_offset: 1208,
            default_ttl: 64,
            disorder: false,
            ipv4_identification: None,
            ipv6_hop_by_hop: false,
            ipv6_dest_opt: false,
            ipv6_dest_opt_fragmentable: false,
            ipv6_routing: false,
            ipv6_second_frag_next_override: None,
        };
        let (response, reply_fd) = handle_send_ip_fragmented_udp(socket, params);
        assert!(!response.ok);
        assert!(reply_fd.is_none());
        let expected_kind =
            if cfg!(any(target_os = "linux", target_os = "android")) { "InvalidInput" } else { "Unsupported" };
        assert_eq!(response.data["error_kind"], expected_kind);
        assert_eq!(response.data["payload_commit_uncertain"], false);
        UdpSocket::bind(source).expect("handler released its inbound descriptor");
    }

    /// Regression: the UDP fragmentation handler parses `target_addr` after
    /// adopting the fd; an invalid address must still close the fd exactly
    /// once. Before the fix the early `target_addr.parse()` error returned
    /// before adoption, leaking the inbound socket descriptor.
    #[test]
    fn invalid_target_addr_closes_inbound_udp_fd() {
        let inbound = UdpSocket::bind("127.0.0.1:0").expect("Internet UDP socket");
        let address = inbound.local_addr().expect("exclusive socket address");
        assert_eq!(
            UdpSocket::bind(address).expect_err("live socket holds its port").kind(),
            std::io::ErrorKind::AddrInUse
        );
        let fd = OwnedFd::from(inbound);

        // Well-formed `IpFragUdpParams` (decode succeeds, handler runs) but a
        // `target_addr` that fails to parse as a SocketAddr — the leak site.
        let request = HelperRequest {
            protocol_version: Some(PROTOCOL_VERSION),
            command: CMD_SEND_IP_FRAGMENTED_UDP.to_string(),
            params: serde_json::to_value(IpFragUdpParams {
                target_addr: "definitely-not-a-socket-addr".into(),
                payload: vec![1, 2, 3],
                split_offset: 1,
                default_ttl: 64,
                disorder: false,
                ipv4_identification: None,
                ipv6_hop_by_hop: false,
                ipv6_dest_opt: false,
                ipv6_dest_opt_fragmentable: false,
                ipv6_routing: false,
                ipv6_second_frag_next_override: None,
            })
            .expect("complete UDP params"),
            session_nonce: None,
        };
        let outcome = crate::dispatch::dispatch_command(&request, Some(fd));

        assert!(!outcome.response.ok, "invalid target_addr must produce an error response");
        assert!(outcome.reply_fd.is_none(), "no reply fd on the parse-error path");
        assert!(outcome.response.error.as_deref().is_some_and(|error| error.starts_with("invalid target_addr:")));
        UdpSocket::bind(address).expect("closed inbound socket releases its exclusive port");
    }
}
