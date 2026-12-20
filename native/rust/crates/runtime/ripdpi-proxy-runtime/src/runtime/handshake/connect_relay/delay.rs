use ripdpi_ws_transport_port::ClientStream;
use std::io::{self, Read};
use std::net::SocketAddr;
use std::time::{Duration, Instant};

use super::super::super::state::RuntimeState;
use super::super::protocol_io::HandshakeKind;
use super::ConnectRelayError;
use super::socks_delay::DelayConnect;
use crate::negotiation::RuntimeProxyProtocolMode;
use crate::runtime::routing::{preferred_targets_for_transport, select_route};
use crate::runtime::state::model::types::RuntimeTransportProtocol;

enum FirstRequestRead {
    Payload(Vec<u8>),
    Closed,
    Pending,
}

/// Time to wait for the first request of a group that needs a payload. A client may open
/// a socket and write later (HTTP preconnect, a slow LAN client), so the long wait keeps
/// payload-based group and domain routing; a client still silent after it is connected
/// without a payload.
const DELAY_CONN_READ_TIMEOUT: Duration = Duration::from_secs(60);
/// Shorter wait on the ports of server-first protocols, whose clients send nothing until
/// the server greeting arrives.
const DELAY_CONN_SERVER_FIRST_PROBE: Duration = Duration::from_secs(1);
/// FTP, Telnet, SMTP, POP3, NNTP, IMAP, SMTP submission, MySQL and VNC.
const SERVER_FIRST_PORTS: [u16; 9] = [21, 23, 25, 110, 119, 143, 587, 3306, 5900];
const DESTINATION_HOST_PROBE_TIMEOUT: Duration = Duration::from_millis(50);

pub(super) fn maybe_delay_connect(
    client: &mut ClientStream,
    state: &RuntimeState,
    target: SocketAddr,
    host_hint: Option<&str>,
    handshake: Option<HandshakeKind>,
) -> Result<DelayConnect, ConnectRelayError> {
    let destination_policy_requires_host = host_hint.is_none() && state.routes.may_need_host();
    if !state.handshake.delayed_connect_enabled() && !destination_policy_requires_host {
        return Ok(DelayConnect::Immediate { success_reply_sent: false });
    }
    let route = select_route(state, target, None, host_hint, true).map_err(|err| ConnectRelayError::new(err, false))?;
    let needs_payload =
        |index| state.routes.requires_delay_payload(index).map_err(|err| ConnectRelayError::new(err, false));
    let mut requires_delay = needs_payload(route.group_index)?;
    let targets = preferred_targets_for_transport(state, target, host_hint, RuntimeTransportProtocol::Tcp);
    let domain_race = state.handshake.is_domain_candidate_race(&targets);
    if domain_race && !requires_delay {
        for &candidate in &targets[1..] {
            if let Ok(alternative) = select_route(state, candidate, None, host_hint, true)
                && needs_payload(alternative.group_index)?
            {
                requires_delay = true;
                break;
            }
        }
    }
    if !requires_delay && !destination_policy_requires_host {
        return Ok(DelayConnect::Immediate { success_reply_sent: false });
    }

    if handshake.is_some() || domain_race {
        let reply = match handshake {
            Some(HandshakeKind::Socks4) => super::SuccessReply::Socks4,
            Some(HandshakeKind::Socks5) => super::SuccessReply::Socks5,
            Some(HandshakeKind::HttpConnect) => super::SuccessReply::HttpConnect,
            None => super::SuccessReply::None,
        };
        return super::socks_delay::connect(client, state, target, route, host_hint, &reply);
    }

    // A server-first protocol (SMTP, IMAP, FTP) sends nothing until the server speaks, so a
    // silent client falls back to the immediate path and its server-first handling.
    let probe = if !requires_delay {
        DESTINATION_HOST_PROBE_TIMEOUT
    } else if SERVER_FIRST_PORTS.contains(&target.port()) {
        DELAY_CONN_SERVER_FIRST_PROBE
    } else {
        DELAY_CONN_READ_TIMEOUT
    };
    let first_request = read_first_request(
        client,
        state.handshake.delayed_connect_buffer_size(),
        probe,
        destination_policy_requires_host,
    )
    .map_err(|err| ConnectRelayError::new(err, true))?;
    let payload = match first_request {
        FirstRequestRead::Payload(payload) => payload,
        FirstRequestRead::Closed => return Ok(DelayConnect::Closed),
        FirstRequestRead::Pending
            if matches!(
                state.handshake.proxy_protocol_mode(),
                RuntimeProxyProtocolMode::Mixed { shadowsocks_enabled: true }
                    | RuntimeProxyProtocolMode::BytePrefixed { shadowsocks_enabled: true }
            ) =>
        {
            return super::socks_delay::connect(client, state, target, route, host_hint, &super::SuccessReply::None);
        }
        FirstRequestRead::Pending => return Ok(DelayConnect::Immediate { success_reply_sent: false }),
    };

    let host = state.relay.extract_relay_payload_host(&payload).or_else(|| host_hint.map(ToOwned::to_owned));
    let route = if state.routes.delayed_route_matches_payload(route.group_index, target, &payload, host.as_deref()) {
        route
    } else {
        state
            .select_next_route(
                &route,
                target,
                Some(&payload),
                host.as_deref(),
                RuntimeTransportProtocol::Tcp,
                ripdpi_proxy_runtime_adapter::model::config::DETECT_CONNECT,
                true,
                None,
            )
            .ok_or_else(|| {
                ConnectRelayError::new(
                    io::Error::new(io::ErrorKind::PermissionDenied, "no matching desync group"),
                    true,
                )
            })?
    };

    Ok(DelayConnect::Delayed { route, payload })
}

/// Reads the client's first request, waiting up to `idle_timeout` for its first byte.
/// A TLS ClientHello split over several reads is reassembled first, as on the
/// immediate path, so host matching and desync never see a truncated record.
fn read_first_request(
    client: &mut ClientStream,
    buffer_size: usize,
    idle_timeout: Duration,
    hostname_policy: bool,
) -> io::Result<FirstRequestRead> {
    let original_timeout = client.read_timeout()?;
    let mut buffer = vec![0u8; buffer_size];
    let mut assembler = ripdpi_proxy_runtime_adapter::protocol_payload::OutboundRequestAssembler::new(hostname_policy);
    let result = (|| {
        loop {
            let now = Instant::now();
            if let Err(err) = client.set_read_timeout(Some(assembler.timeout(now).unwrap_or(idle_timeout))) {
                break Err(err);
            }
            match client.read(&mut buffer) {
                Ok(0) => break Ok(assembler.finish()?.map_or(FirstRequestRead::Closed, FirstRequestRead::Payload)),
                Ok(n) => {
                    if let Some(payload) = assembler.push(&buffer[..n], Instant::now())? {
                        break Ok(FirstRequestRead::Payload(payload));
                    }
                }
                Err(err) if matches!(err.kind(), io::ErrorKind::WouldBlock | io::ErrorKind::TimedOut) => {
                    if let Some(payload) = assembler.flush_on_timeout(Instant::now())? {
                        break Ok(FirstRequestRead::Payload(payload));
                    }
                    if !assembler.is_buffering() {
                        break Ok(FirstRequestRead::Pending);
                    }
                }
                Err(err) => break Err(err),
            }
        }
    })();
    let restore = client.set_read_timeout(original_timeout);
    match (result, restore) {
        (Err(err), _) | (_, Err(err)) => Err(err),
        (Ok(result), Ok(())) => Ok(result),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::runtime::state::model::config::RuntimeConfig;
    use ripdpi_proxy_runtime_adapter::model::config::{
        DestinationDomainMatcher, DestinationDomainMatcherKind, DestinationRoutingAction, DestinationRoutingNetwork,
        DestinationRoutingPolicy, DestinationRoutingRule, DesyncGroup,
    };
    use std::io::Write;
    use std::net::TcpStream;
    use std::net::{Ipv4Addr, TcpListener};

    #[test]
    fn domain_policy_forces_first_payload_read_before_any_egress_connect() {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind client listener");
        let client_addr = listener.local_addr().expect("client listener addr");
        let writer = std::thread::spawn(move || {
            let mut client = TcpStream::connect(client_addr).expect("connect client");
            client.write_all(b"GET / HTTP/1.1\r\nHost: direct.example\r\n\r\n").expect("write first payload");
        });
        let (accepted, _) = listener.accept().expect("accept client");
        let mut accepted = ClientStream::Tcp(accepted);
        let target = SocketAddr::from(([192, 0, 2, 10], 443));
        let config = RuntimeConfig {
            groups: vec![DesyncGroup::new(0)],
            destination_routing: DestinationRoutingPolicy {
                rules: vec![DestinationRoutingRule {
                    action: DestinationRoutingAction::Direct,
                    network: DestinationRoutingNetwork::Tcp,
                    domains: vec![DestinationDomainMatcher {
                        kind: DestinationDomainMatcherKind::Exact,
                        value: "direct.example".to_string(),
                    }],
                    ip_ranges: vec![],
                    destination_ports: vec![],
                }],
                default_action: DestinationRoutingAction::Tunneled,
                canonical_digest: "digest".to_string(),
            },
            ..Default::default()
        };

        let delayed =
            maybe_delay_connect(&mut accepted, &RuntimeState::test(config), target, None, None).expect("policy delay");

        assert!(matches!(delayed, DelayConnect::Delayed { .. }));
        writer.join().expect("writer");
    }

    #[test]
    fn hostless_server_first_flow_uses_tunneled_default_without_waiting_for_client_payload() {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind client listener");
        let client_addr = listener.local_addr().expect("client listener addr");
        let client = std::thread::spawn(move || {
            let _client = TcpStream::connect(client_addr).expect("connect client");
            std::thread::sleep(Duration::from_millis(250));
        });
        let (accepted, _) = listener.accept().expect("accept client");
        let mut accepted = ClientStream::Tcp(accepted);
        let target = SocketAddr::from(([192, 0, 2, 22], 22));
        let config = RuntimeConfig {
            groups: vec![DesyncGroup::new(0)],
            destination_routing: DestinationRoutingPolicy {
                rules: vec![DestinationRoutingRule {
                    action: DestinationRoutingAction::Direct,
                    network: DestinationRoutingNetwork::Tcp,
                    domains: vec![DestinationDomainMatcher {
                        kind: DestinationDomainMatcherKind::Suffix,
                        value: "example".to_string(),
                    }],
                    ip_ranges: vec![],
                    destination_ports: vec![],
                }],
                default_action: DestinationRoutingAction::Tunneled,
                canonical_digest: "digest".to_string(),
            },
            ..Default::default()
        };

        let started = std::time::Instant::now();
        let delayed =
            maybe_delay_connect(&mut accepted, &RuntimeState::test(config), target, None, None).expect("policy probe");

        assert!(matches!(delayed, DelayConnect::Immediate { success_reply_sent: false }));
        assert!(started.elapsed() < Duration::from_millis(200));
        client.join().expect("client");
    }
    #[test]
    fn hostless_flow_reassembles_a_client_hello_split_across_reads() {
        let hello = ripdpi_proxy_runtime_adapter::protocol_payload::build_probe_client_hello("direct.example");
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind client listener");
        let client_addr = listener.local_addr().expect("client listener addr");
        let sent = hello.clone();
        let writer = std::thread::spawn(move || {
            let mut client = TcpStream::connect(client_addr).expect("connect client");
            client.set_nodelay(true).expect("nodelay");
            client.write_all(&sent[..20]).expect("write first ClientHello segment");
            std::thread::sleep(Duration::from_millis(20));
            client.write_all(&sent[20..]).expect("write rest of ClientHello");
        });
        let (accepted, _) = listener.accept().expect("accept client");
        let mut accepted = ClientStream::Tcp(accepted);
        let config = RuntimeConfig {
            groups: vec![DesyncGroup::new(0)],
            destination_routing: DestinationRoutingPolicy {
                rules: vec![DestinationRoutingRule {
                    action: DestinationRoutingAction::Direct,
                    network: DestinationRoutingNetwork::Tcp,
                    domains: vec![DestinationDomainMatcher {
                        kind: DestinationDomainMatcherKind::Exact,
                        value: "direct.example".to_string(),
                    }],
                    ip_ranges: vec![],
                    destination_ports: vec![],
                }],
                default_action: DestinationRoutingAction::Tunneled,
                canonical_digest: "digest".to_string(),
            },
            ..Default::default()
        };
        let target = SocketAddr::from(([192, 0, 2, 10], 443));

        let delayed =
            maybe_delay_connect(&mut accepted, &RuntimeState::test(config), target, None, None).expect("policy delay");

        let DelayConnect::Delayed { payload, .. } = delayed else {
            panic!("a ClientHello must be read before the egress connect");
        };
        assert_eq!(payload, hello, "the delayed path must keep the whole ClientHello, not its first segment");
        writer.join().expect("writer");
    }
    #[test]
    fn payload_group_still_routes_a_client_that_writes_after_the_server_first_probe() {
        let hello = ripdpi_proxy_runtime_adapter::protocol_payload::build_probe_client_hello("late.example");
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind client listener");
        let client_addr = listener.local_addr().expect("client listener addr");
        let sent = hello.clone();
        let writer = std::thread::spawn(move || {
            let mut client = TcpStream::connect(client_addr).expect("connect client");
            // A pooled or preconnected socket writes its ClientHello later than the probe.
            std::thread::sleep(DELAY_CONN_SERVER_FIRST_PROBE + Duration::from_millis(500));
            client.write_all(&sent).expect("write late ClientHello");
        });
        let (accepted, _) = listener.accept().expect("accept client");
        let mut accepted = ClientStream::Tcp(accepted);
        let mut config = RuntimeConfig::default();
        config.network.delay_conn = true;
        config.groups[0].matches.proto = ripdpi_packets::IS_HTTPS;
        let target = SocketAddr::from(([192, 0, 2, 10], 443));

        let delayed =
            maybe_delay_connect(&mut accepted, &RuntimeState::test(config), target, None, None).expect("late client");

        let DelayConnect::Delayed { payload, .. } = delayed else {
            panic!("a client that writes after 1.5 s must keep payload-based routing");
        };
        assert_eq!(payload, hello);
        writer.join().expect("writer");
    }

    #[test]
    fn payload_group_falls_back_to_immediate_connect_for_a_server_first_client() {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind client listener");
        let client_addr = listener.local_addr().expect("client listener addr");
        let (done_tx, done_rx) = std::sync::mpsc::channel::<()>();
        let client = std::thread::spawn(move || {
            let _client = TcpStream::connect(client_addr).expect("connect client");
            // A server-first client waits for the banner and sends nothing.
            let _ = done_rx.recv_timeout(Duration::from_secs(10));
        });
        let (accepted, _) = listener.accept().expect("accept client");
        let mut accepted = ClientStream::Tcp(accepted);
        let mut config = RuntimeConfig::default();
        config.network.delay_conn = true;
        config.groups[0].matches.proto = ripdpi_packets::IS_HTTPS;
        let target = SocketAddr::from(([192, 0, 2, 25], 25));

        let started = std::time::Instant::now();
        let delayed = maybe_delay_connect(&mut accepted, &RuntimeState::test(config), target, None, None)
            .expect("server-first flow must not fail");

        assert!(matches!(delayed, DelayConnect::Immediate { success_reply_sent: false }));
        assert!(started.elapsed() < Duration::from_secs(3), "waited {:?} for a server-first client", started.elapsed());
        done_tx.send(()).expect("release client");
        client.join().expect("client");
    }

    #[test]
    fn unfiltered_syndata_group_reads_the_client_payload_before_connect() {
        use ripdpi_proxy_runtime_adapter::model::config::{OffsetExpr, TcpChainStep, TcpChainStepKind};

        let hello = ripdpi_proxy_runtime_adapter::protocol_payload::build_probe_client_hello("syndata.example");
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind client listener");
        let client_addr = listener.local_addr().expect("client listener addr");
        let sent = hello.clone();
        let writer = std::thread::spawn(move || {
            let mut client = TcpStream::connect(client_addr).expect("connect client");
            client.write_all(&sent).expect("write ClientHello");
        });
        let (accepted, _) = listener.accept().expect("accept client");
        let mut accepted = ClientStream::Tcp(accepted);
        // The production path sets delay_conn for a SynData group (ripdpi-proxy-config test).
        let mut config = RuntimeConfig::default();
        config.network.delay_conn = true;
        config.groups[0].actions.tcp_chain =
            vec![TcpChainStep::new(TcpChainStepKind::SynData, OffsetExpr::absolute(1))];
        let target = SocketAddr::from(([192, 0, 2, 10], 443));

        let delayed =
            maybe_delay_connect(&mut accepted, &RuntimeState::test(config), target, None, None).expect("syndata delay");

        let DelayConnect::Delayed { payload, .. } = delayed else {
            panic!("a syndata group must know the payload before connect");
        };
        assert_eq!(payload, hello);
        writer.join().expect("writer");
    }
}
