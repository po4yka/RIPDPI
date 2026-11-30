use std::io;
use std::net::SocketAddr;
use std::os::fd::{AsFd, BorrowedFd};

use ripdpi_root_helper_protocol::{
    CMD_RECV_ICMP_WRAPPED_UDP, CMD_SEND_ICMP_WRAPPED_UDP, CMD_SEND_RAW_IP_PACKET, CMD_SEND_SYN_HIDE_TCP,
    RawIpPacketParams, RoutedSendParams,
};

use super::RootHelperClient;
use ripdpi_privileged_ops::{IcmpWrappedUdpRecvFilter, IcmpWrappedUdpSpec, ReceivedIcmpWrappedUdp, SynHideTcpSpec};

impl RootHelperClient {
    pub fn send_syn_hide_tcp(
        &self,
        spec: SynHideTcpSpec,
        route_source: BorrowedFd<'_>,
        require_route_mark: bool,
    ) -> io::Result<()> {
        self.send_on_route(CMD_SEND_SYN_HIDE_TCP, spec, route_source, require_route_mark)
    }

    pub fn send_icmp_wrapped_udp(
        &self,
        spec: &IcmpWrappedUdpSpec,
        route_source: BorrowedFd<'_>,
        require_route_mark: bool,
    ) -> io::Result<()> {
        self.send_on_route(CMD_SEND_ICMP_WRAPPED_UDP, spec, route_source, require_route_mark)
    }

    pub fn recv_icmp_wrapped_udp(&self, filter: IcmpWrappedUdpRecvFilter) -> io::Result<ReceivedIcmpWrappedUdp> {
        let params = serde_json::to_value(filter)
            .map_err(|error| io::Error::other(format!("serialize ICMP-wrapped UDP filter: {error}")))?;
        let (resp, _fd) = self.transport.send_command(CMD_RECV_ICMP_WRAPPED_UDP, params, None)?;
        serde_json::from_value(resp.data).map_err(|error| {
            io::Error::new(io::ErrorKind::InvalidData, format!("invalid ICMP-wrapped UDP reply: {error}"))
        })
    }

    /// Sends one raw IP packet through the helper with the short injection timeouts. After a timeout or transport error, calls fail at once with an error [`is_injection_paused`](super::is_injection_paused) accepts until the injection cooldown ends.
    pub fn send_raw_ip_packet<F: AsFd>(
        &self,
        target: SocketAddr,
        packet: &[u8],
        prepare_route: impl FnOnce() -> io::Result<(F, bool)>,
    ) -> io::Result<()> {
        self.injection_breaker.call(prepare_route, |(route_source, require_route_mark)| {
            let send = RawIpPacketParams { target_addr: target.to_string(), packet: packet.to_vec() };
            self.send_on_route(CMD_SEND_RAW_IP_PACKET, send, route_source.as_fd(), require_route_mark)
        })
    }

    fn send_on_route(
        &self,
        command: &str,
        send: impl serde::Serialize,
        route_source: BorrowedFd<'_>,
        require_route_mark: bool,
    ) -> io::Result<()> {
        let params = serde_json::to_value(RoutedSendParams { send, require_route_mark })
            .map_err(|error| io::Error::other(format!("serialize raw send params: {error}")))?;
        let (_response, _fd) = self.transport.send_command(command, params, Some(route_source))?;
        Ok(())
    }
}

#[cfg(test)]
mod injection_tests;

#[cfg(test)]
mod tests {
    use std::net::{Ipv4Addr, SocketAddr, UdpSocket};
    use std::os::unix::net::UnixListener;
    use std::thread;

    use ripdpi_root_helper_protocol::{
        CAPABILITY_VERSION, CMD_PROTOCOL_PREFLIGHT, CMD_SEND_RAW_IP_PACKET, HelperRequest, HelperResponse,
        PROTOCOL_VERSION, recv_message, send_message,
    };

    use super::RootHelperClient;

    #[test]
    fn send_raw_ip_packet_uses_root_helper_command() {
        let socket_path = std::env::temp_dir().join(format!(
            "ripdpi-root-helper-raw-{}-{}.sock",
            std::process::id(),
            unique_suffix()
        ));
        let _ = std::fs::remove_file(&socket_path);
        let nonce_path = format!("{}.nonce", socket_path.to_string_lossy());
        std::fs::write(&nonce_path, test_session_nonce()).expect("write nonce");
        let listener = UnixListener::bind(&socket_path).expect("bind helper socket");
        let source = UdpSocket::bind("127.0.0.1:0").expect("route-source socket");
        let source_address = source.local_addr().expect("route-source address");
        let server = thread::spawn(move || {
            let (stream, _) = listener.accept().expect("accept protocol preflight");
            let (payload, fd) = recv_message(&stream, "client closed").expect("preflight request");
            assert!(fd.is_none());
            let request: HelperRequest = serde_json::from_slice(&payload).expect("preflight JSON");
            assert_eq!(request.command, CMD_PROTOCOL_PREFLIGHT);
            assert_eq!(request.session_nonce.as_deref(), Some(test_session_nonce()));
            let response = serde_json::to_vec(
                &HelperResponse::success(serde_json::Value::Null).with_versions(PROTOCOL_VERSION, CAPABILITY_VERSION),
            )
            .expect("preflight response JSON");
            send_message(&stream, &response, None).expect("preflight response");

            let (stream, _) = listener.accept().expect("accept helper client");
            let (payload, fd) = recv_message(&stream, "client closed").expect("request");
            let received_source = UdpSocket::from(fd.expect("route-source descriptor"));
            assert_eq!(received_source.local_addr().expect("received source address"), source_address);
            let request: HelperRequest = serde_json::from_slice(&payload).expect("request JSON");
            assert_eq!(request.command, CMD_SEND_RAW_IP_PACKET);
            assert_eq!(request.session_nonce.as_deref(), Some(test_session_nonce()));
            assert_eq!(request.params["send"]["target_addr"], "203.0.113.10:443");
            assert_eq!(request.params["send"]["packet"], serde_json::json!([69, 0, 0, 20]));
            assert_eq!(request.params["require_route_mark"], true);
            let response = serde_json::to_vec(
                &HelperResponse::success(serde_json::Value::Null).with_versions(PROTOCOL_VERSION, CAPABILITY_VERSION),
            )
            .expect("response JSON");
            send_message(&stream, &response, None).expect("response");
        });

        let client = RootHelperClient::new(socket_path.to_string_lossy().to_string());
        client
            .send_raw_ip_packet(
                SocketAddr::from((Ipv4Addr::new(203, 0, 113, 10), 443)),
                &[0x45, 0x00, 0x00, 0x14],
                || Ok((source, true)),
            )
            .expect("send raw IP packet");

        server.join().expect("server thread");
        let _ = std::fs::remove_file(socket_path);
        let _ = std::fs::remove_file(nonce_path);
    }

    #[test]
    fn legacy_helper_is_refused_before_consuming_an_icmp_message() {
        let socket_path =
            std::env::temp_dir().join(format!("dpi37-legacy-{}-{}.sock", std::process::id(), unique_suffix()));
        let nonce_path = format!("{}.nonce", socket_path.to_string_lossy());
        std::fs::write(&nonce_path, test_session_nonce()).expect("nonce");
        let listener = UnixListener::bind(&socket_path).expect("listener");
        let server = thread::spawn(move || {
            let (stream, _) = listener.accept().expect("preflight");
            let (bytes, fd) = recv_message(&stream, "closed").expect("request");
            assert!(fd.is_none());
            let request: HelperRequest = serde_json::from_slice(&bytes).expect("request JSON");
            assert_eq!(request.command, CMD_PROTOCOL_PREFLIGHT);
            let response =
                HelperResponse::success(serde_json::Value::Null).with_versions(PROTOCOL_VERSION, CAPABILITY_VERSION);
            send_message(&stream, &serde_json::to_vec(&response).expect("response"), None).expect("preflight reply");
            listener
        });
        let error = RootHelperClient::new(socket_path.to_string_lossy().into_owned())
            .recv_icmp_wrapped_udp(ripdpi_privileged_ops::IcmpWrappedUdpRecvFilter {
                bind_ip: Ipv4Addr::LOCALHOST.into(),
                session_id: None,
                expected_code: None,
                expected_role: None,
                timeout_ms: 1,
            })
            .expect_err("legacy helper must not consume the receive request");
        assert!(crate::root_helper_client::is_not_delivered(&error));
        let listener = server.join().expect("preflight server");
        listener.set_nonblocking(true).expect("nonblocking check");
        assert_eq!(
            listener.accept().expect_err("no receive connection was delivered").kind(),
            std::io::ErrorKind::WouldBlock
        );
        drop(listener);
        std::fs::remove_file(socket_path).expect("remove socket");
        std::fs::remove_file(nonce_path).expect("remove nonce");
    }

    #[test]
    fn icmp_receive_preserves_a_maximum_high_byte_payload() {
        use ripdpi_privileged_ops::{IcmpWrappedUdpRecvFilter, IcmpWrappedUdpRole, ReceivedIcmpWrappedUdp};
        use ripdpi_root_helper_protocol::{CMD_RECV_ICMP_WRAPPED_UDP, bulk_tcp_preflight_data, send_response_message};

        let socket_path =
            std::env::temp_dir().join(format!("dpi37-receive-{}-{}.sock", std::process::id(), unique_suffix()));
        let nonce_path = format!("{}.nonce", socket_path.to_string_lossy());
        std::fs::write(&nonce_path, test_session_nonce()).expect("nonce");
        let listener = UnixListener::bind(&socket_path).expect("listener");
        let expected = ReceivedIcmpWrappedUdp {
            peer: "[::1]:53".parse().expect("peer"),
            service_port: 53,
            payload: vec![255; 65_493],
            session_id: 17,
            icmp_code: 0,
            role: IcmpWrappedUdpRole::ServerReply,
            xor_payload: false,
        };
        let message = expected.clone();
        let server = thread::spawn(move || {
            for command in [CMD_PROTOCOL_PREFLIGHT, CMD_RECV_ICMP_WRAPPED_UDP] {
                let (stream, _) = listener.accept().expect("client connection");
                let (bytes, fd) = recv_message(&stream, "closed").expect("request");
                assert!(fd.is_none());
                let request: HelperRequest = serde_json::from_slice(&bytes).expect("request JSON");
                assert_eq!(request.command, command);
                let data = if command == CMD_PROTOCOL_PREFLIGHT {
                    bulk_tcp_preflight_data()
                } else {
                    serde_json::to_value(&message).expect("message")
                };
                let response = HelperResponse::success(data).with_versions(PROTOCOL_VERSION, CAPABILITY_VERSION);
                send_response_message(&stream, command, &serde_json::to_vec(&response).expect("response"), None)
                    .expect("reply");
            }
        });
        let received = RootHelperClient::new(socket_path.to_string_lossy().into_owned())
            .recv_icmp_wrapped_udp(IcmpWrappedUdpRecvFilter {
                bind_ip: Ipv4Addr::LOCALHOST.into(),
                session_id: Some(17),
                expected_code: Some(0),
                expected_role: Some(IcmpWrappedUdpRole::ServerReply),
                timeout_ms: 1,
            })
            .expect("complete ICMP receive response");
        assert_eq!(received, expected);
        server.join().expect("server");
        std::fs::remove_file(socket_path).expect("remove socket");
        std::fs::remove_file(nonce_path).expect("remove nonce");
    }

    fn unique_suffix() -> u128 {
        std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).expect("clock").as_nanos()
    }

    fn test_session_nonce() -> &'static str {
        "abcdefghijklmnopqrstuvwxyzABCDEF"
    }
}
