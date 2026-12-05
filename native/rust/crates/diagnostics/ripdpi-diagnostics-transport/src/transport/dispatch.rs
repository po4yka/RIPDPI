use std::net::SocketAddr;
use std::sync::atomic::AtomicBool;

use super::abort::AbortCheck;
use super::abort::cancellation_reason;
use super::address::{candidate_address_groups, resolve_addresses_with_timeout_and_abort};
use super::route_experiment::{relay_udp_direct_with_route_experiment, route_identity};
use super::socks5::{
    connect_via_socks5_observed, connect_via_socks5_unix_observed, relay_udp_via_socks5_matching,
    relay_udp_via_socks5_unix_matching,
};
use super::tcp::connect_direct_observed;
use super::types::{
    TargetAddress, TransportConfig, TransportConnectError, TransportConnectResult, TransportError, UdpRelayResult,
};
use super::udp::{ProbeExchange, UdpDatagrams, UdpExchange, UdpProbe, relay_udp_direct_exchange};

pub fn connect_transport_observed(
    targets: &[TargetAddress],
    port: u16,
    transport: &TransportConfig,
) -> Result<TransportConnectResult, TransportConnectError> {
    connect_transport(targets, port, transport, None)
}

pub fn connect_transport_observed_with_abort(
    targets: &[TargetAddress],
    port: u16,
    transport: &TransportConfig,
    should_abort: &dyn Fn() -> Option<&'static str>,
) -> Result<TransportConnectResult, TransportConnectError> {
    connect_transport(targets, port, transport, Some(should_abort))
}

fn connect_transport(
    targets: &[TargetAddress],
    port: u16,
    transport: &TransportConfig,
    should_abort: Option<AbortCheck<'_>>,
) -> Result<TransportConnectResult, TransportConnectError> {
    match transport {
        TransportConfig::Direct { route_experiment } => {
            connect_direct_observed(targets, port, route_experiment.as_ref(), should_abort)
        }
        TransportConfig::Socks5 { host, port: proxy_port, credentials } => {
            connect_via_socks5_observed(targets, port, host, *proxy_port, credentials.as_ref(), should_abort)
        }
        TransportConfig::Socks5Unix { path, credentials } => {
            connect_via_socks5_unix_observed(targets, port, path, credentials.as_ref(), should_abort)
        }
    }
}

pub fn relay_udp_payload_observed(
    targets: &[TargetAddress],
    port: u16,
    transport: &TransportConfig,
    payload: &[u8],
) -> Result<UdpRelayResult, TransportError> {
    relay_udp_payload_matching_observed(targets, port, transport, payload, &|_| true)
}

pub fn relay_udp_payload_matching_observed(
    targets: &[TargetAddress],
    port: u16,
    transport: &TransportConfig,
    payload: &[u8],
    accept_response: &dyn Fn(&[u8]) -> bool,
) -> Result<UdpRelayResult, TransportError> {
    relay_udp_with_cancel(targets, port, transport, payload, accept_response, None)
}

pub fn relay_quic_probe_observed(
    targets: &[TargetAddress],
    port: u16,
    transport: &TransportConfig,
    cancel: &AtomicBool,
    prepare: &mut dyn FnMut() -> Option<(Vec<u8>, Vec<u8>)>,
    matcher: &dyn Fn(&[u8], &[u8]) -> bool,
) -> Result<(UdpRelayResult, Vec<u8>), TransportError> {
    let mut probe = UdpProbe {
        cancel: Some(cancel),
        prepare: &mut || {
            prepare().map(|(initial, repeat)| UdpDatagrams { initial: initial.into(), repeat: repeat.into() })
        },
        matcher,
    };
    relay_udp_probe(resolve_udp_candidates(targets, port, probe.cancel), transport, &mut probe)
        .map(|(result, request)| (result, request.into_owned()))
}

fn resolve_udp_candidates<'a>(
    targets: &'a [TargetAddress],
    port: u16,
    cancel: Option<&'a AtomicBool>,
) -> impl Iterator<Item = Result<Vec<SocketAddr>, TransportError>> + 'a {
    candidate_address_groups(targets, port, move |target, port, timeout| {
        let check_abort = || cancellation_reason(cancel);
        resolve_addresses_with_timeout_and_abort(target, port, timeout, Some(&check_abort))
    })
}

fn relay_udp_with_cancel(
    targets: &[TargetAddress],
    port: u16,
    transport: &TransportConfig,
    payload: &[u8],
    accept_response: &dyn Fn(&[u8]) -> bool,
    cancel: Option<&AtomicBool>,
) -> Result<UdpRelayResult, TransportError> {
    UdpExchange::check_attempt(cancel)?;
    relay_udp_candidates(resolve_udp_candidates(targets, port, cancel), transport, payload, accept_response, cancel)
}

fn relay_udp_candidates(
    groups: impl Iterator<Item = Result<Vec<SocketAddr>, TransportError>>,
    transport: &TransportConfig,
    payload: &[u8],
    accept_response: &dyn Fn(&[u8]) -> bool,
    cancel: Option<&AtomicBool>,
) -> Result<UdpRelayResult, TransportError> {
    let mut probe = UdpProbe {
        cancel,
        prepare: &mut || Some(UdpDatagrams::fixed(payload)),
        matcher: &|_, response| accept_response(response),
    };
    relay_udp_probe(groups, transport, &mut probe).map(|(result, _)| result)
}

fn relay_udp_probe<'a>(
    groups: impl Iterator<Item = Result<Vec<SocketAddr>, TransportError>>,
    transport: &TransportConfig,
    probe: &mut UdpProbe<'a>,
) -> Result<ProbeExchange<'a>, TransportError> {
    let cancel = probe.cancel;
    UdpExchange::check_attempt(cancel)?;
    let mut last_error = TransportError::NoSocketAddrs;
    let mut attempted = false;
    for group in groups {
        UdpExchange::check_attempt(cancel)?;
        let destinations = match group {
            Ok(destinations) => destinations,
            Err(error) => {
                if !attempted {
                    last_error = error;
                }
                continue;
            }
        };
        attempted = true;
        if let TransportConfig::Direct { route_experiment: Some(config) } = transport {
            let identity = route_identity(&destinations);
            match relay_udp_direct_with_route_experiment(&destinations, config, &identity, probe) {
                Ok(result) => return Ok(result),
                Err(TransportError::InvalidProbePayload) => return Err(TransportError::InvalidProbePayload),
                Err(error) => {
                    UdpExchange::check_attempt(cancel)?;
                    last_error.keep_stronger_udp_failure(error);
                    continue;
                }
            }
        }
        for destination in destinations {
            let packets = probe.datagrams()?;
            let accept_response = |response: &[u8]| (probe.matcher)(&packets.initial, response);
            let result = match transport {
                TransportConfig::Direct { .. } => relay_udp_direct_exchange(
                    destination,
                    &packets.initial,
                    Some(&packets.repeat),
                    &accept_response,
                    cancel,
                )
                .map(|(bytes, local_addr)| (bytes, Some(local_addr))),
                TransportConfig::Socks5 { host, port, credentials } => relay_udp_via_socks5_matching(
                    host,
                    *port,
                    destination,
                    &packets.initial,
                    credentials.as_ref(),
                    &accept_response,
                    cancel,
                )
                .map(|(bytes, local_addr)| (bytes, Some(local_addr))),
                TransportConfig::Socks5Unix { path, credentials } => relay_udp_via_socks5_unix_matching(
                    path,
                    destination,
                    &packets.initial,
                    credentials.as_ref(),
                    &accept_response,
                    cancel,
                )
                .map(|bytes| (bytes, None)),
            };
            match result {
                Ok((bytes, local_addr)) => {
                    let reply = UdpRelayResult {
                        payload: bytes,
                        connected_addr: Some(destination),
                        local_addr,
                        route_report: None,
                    };
                    return Ok((reply, packets.initial));
                }
                Err(error) => last_error.keep_stronger_udp_failure(error),
            }
        }
    }
    UdpExchange::check_attempt(cancel)?;
    Err(last_error)
}

#[cfg(test)]
mod tests {
    use std::io::{Read, Write};
    use std::net::{IpAddr, Ipv4Addr, TcpListener, UdpSocket};
    use std::thread;
    use std::time::{Duration, Instant};

    use ripdpi_diagnostics_contracts::util::with_scan_io_deadline;

    use super::{
        candidate_address_groups, connect_transport_observed, relay_udp_candidates, relay_udp_payload_observed,
    };
    use crate::transport::{Socks5Credentials, TargetAddress, TransportConfig};
    use crate::transport::{TransportFailureStage, relay_udp_direct};
    use std::cell::Cell;

    fn assert_udp_ignores_unrelated_sender(route_experiment: bool) {
        let server = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
        let address = server.local_addr().unwrap();
        let worker = thread::spawn(move || {
            let mut buf = [0; 16];
            let (_, peer) = server.recv_from(&mut buf).unwrap();
            let other = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
            other.send_to(b"unrelated", peer).unwrap();
            thread::sleep(Duration::from_millis(30));
            server.send_to(b"valid", peer).unwrap();
        });
        let route_experiment = route_experiment.then_some(crate::transport::RouteExperimentConfig {
            stable_flow_attempts: 1,
            diversity_buckets: 1,
            diversity_on_failure_only: false,
            session_seed: 44,
        });
        let result = relay_udp_payload_observed(
            &[TargetAddress::Ip(address.ip())],
            address.port(),
            &TransportConfig::Direct { route_experiment },
            b"probe",
        )
        .unwrap();
        worker.join().unwrap();
        assert_eq!(result.payload, b"valid");
    }

    #[test]
    fn direct_udp_ignores_unrelated_sender() {
        assert_udp_ignores_unrelated_sender(false);
    }

    #[test]
    fn route_udp_ignores_unrelated_sender() {
        assert_udp_ignores_unrelated_sender(true);
    }

    #[test]
    fn direct_udp_rejects_io_after_scan_deadline() {
        let server = "127.0.0.1:9".parse().expect("socket address");
        let result = with_scan_io_deadline(Some(Instant::now() - Duration::from_millis(1)), || {
            relay_udp_direct(server, b"probe")
        });

        assert_eq!(result.unwrap_err().to_string(), "scan_deadline_exceeded");
    }

    fn socks_udp_fixture(
        wrong_source: bool,
        fallback: bool,
    ) -> Result<crate::transport::UdpRelayResult, crate::transport::TransportError> {
        let relay = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind UDP relay");
        let relay_addr = relay.local_addr().expect("UDP relay address");
        let control = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind SOCKS control");
        let control_addr = control.local_addr().expect("SOCKS control address");
        let server = thread::spawn(move || {
            for attempt in 0..if fallback { 2 } else { 1 } {
                let (mut stream, _) = control.accept().expect("accept SOCKS control");
                let mut greeting = [0u8; 3];
                stream.read_exact(&mut greeting).expect("read greeting");
                assert_eq!(greeting, [0x05, 0x01, 0x02]);
                stream.write_all(&[0x05, 0x02]).expect("select USERPASS");
                let mut auth = [0u8; 14];
                stream.read_exact(&mut auth).expect("read credentials");
                assert_eq!(&auth, b"\x01\x07attempt\x04test");
                stream.write_all(&[0x01, 0x00]).expect("accept credentials");
                let mut associate = [0u8; 10];
                stream.read_exact(&mut associate).expect("read UDP ASSOCIATE");
                assert_eq!(associate[1], 0x80);
                stream.write_all(&[5, 7, 0, 1, 0, 0, 0, 0, 0, 0]).expect("reject private association");
                let mut closed = [0];
                assert_eq!(stream.read(&mut closed).expect("close rejected control"), 0);
                let (mut stream, _) = control.accept().expect("accept standard fallback");
                stream.read_exact(&mut greeting).expect("read fallback greeting");
                assert_eq!(greeting, [5, 1, 2]);
                stream.write_all(&[5, 2]).expect("select fallback auth");
                stream.read_exact(&mut auth).expect("read fallback credentials");
                assert_eq!(&auth, b"\x01\x07attempt\x04test");
                stream.write_all(&[1, 0]).expect("accept fallback auth");
                stream.read_exact(&mut associate).expect("read standard association");
                assert_eq!(associate, [5, 3, 0, 1, 0, 0, 0, 0, 0, 0]);
                let port = relay_addr.port().to_be_bytes();
                stream
                    .write_all(&[0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, port[0], port[1]])
                    .expect("write UDP relay address");
                let mut frame = [0u8; 256];
                let (size, peer) = relay.recv_from(&mut frame).expect("receive UDP frame");
                if wrong_source || (fallback && attempt == 0) {
                    frame[4..8].copy_from_slice(&[8, 8, 8, 8]);
                }
                relay.send_to(&frame[..size], peer).expect("echo UDP frame");
                if !(wrong_source || fallback && attempt == 0) {
                    stream.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
                    assert_eq!(stream.read(&mut closed).expect("close completed control"), 0);
                }
            }
        });

        let credentials = Socks5Credentials::new("attempt", "test").expect("valid credentials");
        let targets =
            [TargetAddress::Host("fallback.invalid".into()), TargetAddress::Ip(IpAddr::V4(Ipv4Addr::new(1, 1, 1, 1)))];
        let calls = Cell::new(0);
        let groups = candidate_address_groups(&targets, 443, |_, _, timeout| {
            calls.set(calls.get() + 1);
            if fallback {
                Ok(vec!["2.2.2.2:443".parse().unwrap()])
            } else {
                thread::sleep(timeout + Duration::from_millis(1));
                Err(crate::transport::DnsResolveError::Timeout)
            }
        });
        let result = with_scan_io_deadline(Some(Instant::now() + Duration::from_secs(1)), || {
            relay_udp_candidates(
                groups,
                &TransportConfig::Socks5 {
                    host: Ipv4Addr::LOCALHOST.to_string(),
                    port: control_addr.port(),
                    credentials: Some(credentials),
                },
                b"quic probe",
                &|_| true,
                None,
            )
        });
        server.join().expect("SOCKS fixture thread");
        if !wrong_source {
            assert_eq!(calls.get(), usize::from(fallback));
        }
        result
    }

    #[test]
    fn authenticated_socks_transport_relays_udp_payload() {
        assert_eq!(socks_udp_fixture(false, false).unwrap().payload, b"quic probe");
    }

    #[test]
    fn socks_udp_resolves_fallback_after_failed_pinned_peer() {
        let result = socks_udp_fixture(false, true).unwrap();
        assert_eq!(result.payload, b"quic probe");
        assert_eq!(result.connected_addr, Some("2.2.2.2:443".parse().unwrap()));
    }

    #[test]
    fn socks_udp_rejects_unrelated_encapsulated_source() {
        assert!(socks_udp_fixture(true, false).is_err());
    }
    #[test]
    fn pinned_udp_succeeds_without_stalled_fallback_resolution() {
        for experiment in [
            None,
            Some(crate::transport::RouteExperimentConfig {
                stable_flow_attempts: 1,
                diversity_buckets: 1,
                diversity_on_failure_only: false,
                session_seed: 44,
            }),
        ] {
            let server = UdpSocket::bind("127.0.0.1:0").unwrap();
            server.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
            let address = server.local_addr().unwrap();
            let worker = thread::spawn(move || {
                let mut buf = [0; 16];
                if let Ok((size, peer)) = server.recv_from(&mut buf) {
                    server.send_to(&buf[..size], peer).unwrap();
                }
            });
            let targets = [TargetAddress::Host("fallback.invalid".into()), TargetAddress::Ip(address.ip())];
            let calls = Cell::new(0);
            let result = with_scan_io_deadline(Some(Instant::now() + Duration::from_secs(1)), || {
                let groups = candidate_address_groups(&targets, address.port(), |_, _, timeout| {
                    calls.set(calls.get() + 1);
                    thread::sleep(timeout + Duration::from_millis(1));
                    Err(crate::transport::DnsResolveError::Timeout)
                });
                relay_udp_candidates(
                    groups,
                    &TransportConfig::Direct { route_experiment: experiment },
                    b"probe",
                    &|_| true,
                    None,
                )
            });
            worker.join().unwrap();
            assert_eq!(result.unwrap().payload, b"probe");
            assert_eq!(calls.get(), 0);
        }
    }

    #[test]
    fn udp_resolves_fallback_after_failed_pinned_peer() {
        for experiment in [
            None,
            Some(crate::transport::RouteExperimentConfig {
                stable_flow_attempts: 1,
                diversity_buckets: 1,
                diversity_on_failure_only: false,
                session_seed: 44,
            }),
        ] {
            let server = UdpSocket::bind("127.0.0.1:0").unwrap();
            server.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
            let address = server.local_addr().unwrap();
            let worker = thread::spawn(move || {
                let mut buf = [0; 16];
                if let Ok((size, peer)) = server.recv_from(&mut buf) {
                    server.send_to(&buf[..size], peer).unwrap();
                }
            });
            let targets =
                [TargetAddress::Ip("127.0.0.2".parse().unwrap()), TargetAddress::Host("fallback.invalid".into())];
            let calls = Cell::new(0);
            let groups = candidate_address_groups(&targets, address.port(), |_, _, _| {
                calls.set(calls.get() + 1);
                Ok(vec![address])
            });
            let result = relay_udp_candidates(
                groups,
                &TransportConfig::Direct { route_experiment: experiment },
                b"probe",
                &|_| true,
                None,
            );
            worker.join().unwrap();
            assert_eq!(result.unwrap().payload, b"probe");
            assert_eq!(calls.get(), 1);
        }
    }
    #[test]
    fn failed_fallback_dns_preserves_udp_failure() {
        let server = UdpSocket::bind("127.0.0.1:0").unwrap();
        let port = server.local_addr().unwrap().port();
        let targets = [TargetAddress::Ip("127.0.0.2".parse().unwrap()), TargetAddress::Host("invalid\0host".into())];
        let error =
            relay_udp_payload_observed(&targets, port, &TransportConfig::Direct { route_experiment: None }, b"probe")
                .unwrap_err();
        assert!(
            matches!(
                error,
                crate::transport::TransportError::UdpRecvFailed { .. }
                    | crate::transport::TransportError::UdpRecvTimeout
                    | crate::transport::TransportError::UdpRecvWouldBlock
            ),
            "{error:?}"
        );
    }

    #[test]
    fn empty_direct_target_list_reports_dns_resolution_stage() {
        let error = connect_transport_observed(&[], 443, &TransportConfig::Direct { route_experiment: None })
            .expect_err("empty target list must fail");

        assert_eq!(error.stage, TransportFailureStage::DnsResolution);
        assert_eq!(error.message, "no_socket_addrs");
    }
}

#[cfg(test)]
mod correlation_tests {
    use std::io::{Read, Write};
    use std::net::{TcpListener, UdpSocket};
    use std::thread;
    use std::time::{Duration, Instant};

    use super::{TargetAddress, TransportConfig, relay_udp_payload_observed};
    use ripdpi_diagnostics_contracts::util::with_scan_io_deadline;

    #[test]
    fn dpi24_filtered_udp_waits_for_matching_payload_and_generic_keeps_first_reply() {
        for experiment in [false, true] {
            for matching in [false, true] {
                let server = UdpSocket::bind("127.0.0.1:0").unwrap();
                let address = server.local_addr().unwrap();
                let worker = thread::spawn(move || {
                    let mut bytes = [0; 16];
                    let (_, peer) = server.recv_from(&mut bytes).unwrap();
                    server.send_to(b"stale", peer).unwrap();
                    server.send_to(b"valid", peer).unwrap();
                });
                let config = TransportConfig::Direct {
                    route_experiment: experiment.then_some(crate::transport::RouteExperimentConfig {
                        stable_flow_attempts: 1,
                        diversity_buckets: 1,
                        diversity_on_failure_only: false,
                        session_seed: 987,
                    }),
                };
                let targets = [TargetAddress::Ip(address.ip())];
                let result = if matching {
                    super::relay_udp_payload_matching_observed(&targets, address.port(), &config, b"probe", &|bytes| {
                        bytes == b"valid"
                    })
                } else {
                    relay_udp_payload_observed(&targets, address.port(), &config, b"probe")
                }
                .unwrap();
                worker.join().unwrap();
                assert_eq!(result.payload, if matching { b"valid" } else { b"stale" });
            }
        }
    }

    #[test]
    fn dpi24_rejected_udp_payloads_do_not_extend_the_receive_deadline() {
        for experiment in [false, true] {
            let server = UdpSocket::bind("127.0.0.1:0").unwrap();
            let address = server.local_addr().unwrap();
            let worker = thread::spawn(move || {
                let mut bytes = [0; 16];
                let (_, peer) = server.recv_from(&mut bytes).unwrap();
                let until = Instant::now() + Duration::from_millis(200);
                while Instant::now() < until {
                    let _ = server.send_to(b"stale", peer);
                    thread::sleep(Duration::from_millis(2));
                }
            });
            let config = TransportConfig::Direct {
                route_experiment: experiment.then_some(crate::transport::RouteExperimentConfig {
                    stable_flow_attempts: 1,
                    diversity_buckets: 1,
                    diversity_on_failure_only: false,
                    session_seed: 988,
                }),
            };
            let started = Instant::now();
            let result = with_scan_io_deadline(Some(started + Duration::from_millis(80)), || {
                super::relay_udp_payload_matching_observed(
                    &[TargetAddress::Ip(address.ip())],
                    address.port(),
                    &config,
                    b"probe",
                    &|_| false,
                )
            });
            let elapsed = started.elapsed();
            worker.join().unwrap();
            assert!(result.is_err());
            assert!(elapsed < Duration::from_millis(180), "rejected traffic extended wait to {elapsed:?}");
        }
    }

    #[test]
    fn dpi24_socks_udp_filter_waits_for_matching_encapsulated_payload() {
        let relay = UdpSocket::bind("127.0.0.1:0").unwrap();
        let relay_addr = relay.local_addr().unwrap();
        let control = TcpListener::bind("127.0.0.1:0").unwrap();
        let control_addr = control.local_addr().unwrap();
        let server = thread::spawn(move || {
            let (mut stream, _) = control.accept().unwrap();
            let mut greeting = [0; 3];
            stream.read_exact(&mut greeting).unwrap();
            assert_eq!(greeting, [5, 1, 0]);
            stream.write_all(&[5, 0]).unwrap();
            let mut associate = [0; 10];
            stream.read_exact(&mut associate).unwrap();
            assert_eq!(associate[1], 3);
            let port = relay_addr.port().to_be_bytes();
            stream.write_all(&[5, 0, 0, 1, 127, 0, 0, 1, port[0], port[1]]).unwrap();
            let mut frame = [0; 256];
            let (size, peer) = relay.recv_from(&mut frame).unwrap();
            frame[2] = 1;
            relay.send_to(&frame[..size], peer).unwrap();
            frame[2] = 0;
            frame[7] ^= 1;
            relay.send_to(&frame[..size], peer).unwrap();
            frame[7] ^= 1;
            frame[size - 5..size].copy_from_slice(b"stale");
            relay.send_to(&frame[..size], peer).unwrap();

            let mut valid = vec![0, 0, 0, 3, 9];
            valid.extend_from_slice(b"192.0.2.1");
            valid.extend_from_slice(&443u16.to_be_bytes());
            valid.extend_from_slice(b"valid");
            relay.send_to(&valid, peer).unwrap();
            stream.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
            assert_eq!(stream.read(&mut [0]).unwrap(), 0);
        });
        let result = super::relay_udp_payload_matching_observed(
            &[TargetAddress::Ip("192.0.2.1".parse().unwrap())],
            443,
            &TransportConfig::Socks5 { host: "127.0.0.1".into(), port: control_addr.port(), credentials: None },
            b"probe",
            &|bytes| bytes == b"valid",
        )
        .unwrap();
        server.join().unwrap();
        assert_eq!(result.payload, b"valid");
    }

    #[test]
    fn direct_and_route_udp_receive_the_complete_datagram() {
        use crate::transport::RouteExperimentConfig;

        for host in ["127.0.0.1", "::1"] {
            for route_experiment in [false, true] {
                let server = UdpSocket::bind((host, 0)).unwrap();
                server.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
                let address = server.local_addr().unwrap();
                let worker = thread::spawn(move || {
                    let mut query = [0; 5];
                    for size in [2048, 2049, 3000] {
                        let (read, peer) = server.recv_from(&mut query).unwrap();
                        assert_eq!(&query[..read], b"probe");
                        server.send_to(&vec![42; size], peer).unwrap();
                    }
                });
                let config = TransportConfig::Direct {
                    route_experiment: route_experiment.then_some(RouteExperimentConfig {
                        stable_flow_attempts: 1,
                        diversity_buckets: 1,
                        diversity_on_failure_only: true,
                        session_seed: u64::from(address.port()),
                    }),
                };
                for size in [2048, 2049, 3000] {
                    let result = relay_udp_payload_observed(
                        &[TargetAddress::Ip(address.ip())],
                        address.port(),
                        &config,
                        b"probe",
                    )
                    .unwrap();
                    assert_eq!(result.payload, vec![42; size]);
                }
                worker.join().unwrap();
            }
        }
    }

    #[test]
    fn cancelled_udp_exchange_does_not_send_another_datagram() {
        use std::sync::atomic::{AtomicBool, Ordering};

        let cancel = AtomicBool::new(false);
        let server = UdpSocket::bind("127.0.0.1:0").unwrap();
        server.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
        let address = server.local_addr().unwrap();
        thread::scope(|scope| {
            let worker = scope.spawn(|| {
                let mut packet = [0; 5];
                let (read, _) = server.recv_from(&mut packet).unwrap();
                assert_eq!(&packet[..read], b"probe");
                cancel.store(true, Ordering::Release);
                server.set_read_timeout(Some(Duration::from_millis(800))).unwrap();
                assert!(server.recv_from(&mut packet).is_err(), "sent after cancellation");
            });
            let started = Instant::now();
            let result = super::relay_udp_with_cancel(
                &[TargetAddress::Ip(address.ip())],
                address.port(),
                &TransportConfig::Direct { route_experiment: None },
                b"probe",
                &|_| true,
                Some(&cancel),
            );
            assert!(matches!(result, Err(super::TransportError::ProbeAborted("cancelled"))));
            assert!(started.elapsed() < Duration::from_millis(500));
            worker.join().unwrap();
        });
    }

    #[test]
    fn socks_udp_control_shares_scan_deadline_across_fragmented_reads() {
        let proxy = TcpListener::bind("127.0.0.1:0").unwrap();
        let address = proxy.local_addr().unwrap();
        let worker = thread::spawn(move || {
            let (mut control, _) = proxy.accept().unwrap();
            control.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
            let mut greeting = [0; 3];
            control.read_exact(&mut greeting).unwrap();
            assert_eq!(greeting, [5, 1, 0]);
            thread::sleep(Duration::from_millis(100));
            control.write_all(&[5]).unwrap();
            thread::sleep(Duration::from_millis(100));
            assert_eq!(control.read(&mut greeting).unwrap(), 0);
        });
        let started = Instant::now();
        let result = with_scan_io_deadline(Some(started + Duration::from_millis(175)), || {
            relay_udp_payload_observed(
                &[TargetAddress::Ip("192.0.2.1".parse().unwrap())],
                443,
                &TransportConfig::Socks5 { host: address.ip().to_string(), port: address.port(), credentials: None },
                b"probe",
            )
        });
        assert!(matches!(result, Err(super::TransportError::ScanDeadlineExceeded)));
        assert!(started.elapsed() < Duration::from_millis(450));
        worker.join().unwrap();
    }

    #[test]
    fn direct_udp_repeats_with_the_new_datagram_and_same_context() {
        use std::sync::atomic::AtomicBool;

        let server = UdpSocket::bind("127.0.0.1:0").unwrap();
        server.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
        let address = server.local_addr().unwrap();
        let worker = thread::spawn(move || {
            let mut bytes = [0; 5];
            let (size, first_peer) = server.recv_from(&mut bytes).unwrap();
            assert_eq!(&bytes[..size], b"first");
            let (size, repeat_peer) = server.recv_from(&mut bytes).unwrap();
            assert_eq!(repeat_peer, first_peer);
            assert_eq!(&bytes[..size], b"next");
            server.send_to(b"answer", repeat_peer).unwrap();
        });
        let cancel = AtomicBool::new(false);
        let (response, context) = super::relay_quic_probe_observed(
            &[TargetAddress::Ip(address.ip())],
            address.port(),
            &TransportConfig::Direct { route_experiment: None },
            &cancel,
            &mut || Some((b"first".to_vec(), b"next".to_vec())),
            &|request, answer| request == b"first" && answer == b"answer",
        )
        .unwrap();
        worker.join().unwrap();
        assert_eq!(context, b"first");
        assert_eq!(response.payload, b"answer");
    }

    #[test]
    fn stable_route_attempts_do_not_accept_the_previous_context() {
        use crate::transport::RouteExperimentConfig;
        use std::sync::atomic::AtomicBool;

        let server = UdpSocket::bind("127.0.0.1:0").unwrap();
        server.set_read_timeout(Some(Duration::from_secs(3))).unwrap();
        let address = server.local_addr().unwrap();
        let worker = thread::spawn(move || {
            let mut bytes = [0; 5];
            let (size, first_peer) = server.recv_from(&mut bytes).unwrap();
            assert_eq!(&bytes[..size], b"first");
            let (size, other_peer) = server.recv_from(&mut bytes).unwrap();
            assert_eq!(other_peer, first_peer);
            assert_eq!(&bytes[..size], b"other");
            server.send_to(b"first", other_peer).unwrap();
            server.send_to(b"other", other_peer).unwrap();
        });
        let cancel = AtomicBool::new(false);
        let mut contexts = [b"first", b"other"].into_iter();
        let (response, context) = super::relay_quic_probe_observed(
            &[TargetAddress::Ip(address.ip())],
            address.port(),
            &TransportConfig::Direct {
                route_experiment: Some(RouteExperimentConfig {
                    stable_flow_attempts: 2,
                    diversity_buckets: 1,
                    diversity_on_failure_only: true,
                    session_seed: u64::from(address.port()),
                }),
            },
            &cancel,
            &mut || contexts.next().map(|bytes| (bytes.to_vec(), b"repeat".to_vec())),
            &|request, answer| request == answer,
        )
        .unwrap();
        worker.join().unwrap();
        assert_eq!(context, b"other");
        assert_eq!(response.payload, b"other");
    }

    #[test]
    fn standard_socks_association_ends_when_control_closes() {
        let relay = UdpSocket::bind("127.0.0.1:0").unwrap();
        relay.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
        let relay_addr = relay.local_addr().unwrap();
        let control = TcpListener::bind("127.0.0.1:0").unwrap();
        let control_addr = control.local_addr().unwrap();
        let worker = thread::spawn(move || {
            let (mut stream, _) = control.accept().unwrap();
            stream.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
            let mut greeting = [0; 3];
            stream.read_exact(&mut greeting).unwrap();
            assert_eq!(greeting, [5, 1, 0]);
            stream.write_all(&[5, 0]).unwrap();
            let mut association = [0; 10];
            stream.read_exact(&mut association).unwrap();
            let port = relay_addr.port().to_be_bytes();
            stream.write_all(&[5, 0, 0, 1, 127, 0, 0, 1, port[0], port[1]]).unwrap();
            relay.recv_from(&mut [0; 32]).unwrap();
            drop(stream);
            thread::sleep(Duration::from_millis(450));
            drop(relay);
        });
        let started = Instant::now();
        let result = relay_udp_payload_observed(
            &[TargetAddress::Ip("192.0.2.1".parse().unwrap())],
            443,
            &TransportConfig::Socks5 { host: "127.0.0.1".into(), port: control_addr.port(), credentials: None },
            b"probe",
        );
        assert!(matches!(
            result,
            Err(super::TransportError::UdpRecvFailed { kind: std::io::ErrorKind::UnexpectedEof, .. })
        ));
        assert!(started.elapsed() < Duration::from_millis(400));
        worker.join().unwrap();
    }

    #[test]
    fn candidate_fallback_preserves_the_matching_peer_failure() {
        use std::sync::atomic::AtomicBool;

        let first = UdpSocket::bind("127.0.0.1:0").unwrap();
        first.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
        let peer = first.local_addr().unwrap();
        let worker = thread::spawn(move || {
            let mut request = [0; 5];
            let (size, client) = first.recv_from(&mut request).unwrap();
            assert_eq!(&request[..size], b"probe");
            first.send_to(b"invalid", client).unwrap();
            first.recv_from(&mut request).unwrap();
            thread::sleep(Duration::from_millis(700));
        });
        let cancel = AtomicBool::new(false);
        let mut probe = super::UdpProbe {
            cancel: Some(&cancel),
            prepare: &mut || Some(super::UdpDatagrams::fixed(b"probe")),
            matcher: &|_, response| response == b"valid",
        };
        let groups = [Ok(vec![peer, "127.0.0.1:0".parse().unwrap()])].into_iter();
        let result = super::relay_udp_probe(groups, &TransportConfig::Direct { route_experiment: None }, &mut probe);
        assert!(matches!(result, Err(super::TransportError::UdpRecvUnmatched)));
        worker.join().unwrap();
    }
}
