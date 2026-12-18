use super::super::client_receive::{UdpClientReceiveConfig, receive_and_forward_udp_client_packet};
use super::super::flow_selection::try_advance_udp_preferred_target;
use super::super::remote_feedback::new_budget;
use super::*;
use crate::sync::{Arc, AtomicBool};
use ripdpi_proxy_runtime_adapter::udp_desync::QuicClientHello;

const COALESCED: &[u8] = include_bytes!(concat!(
    env!("CARGO_MANIFEST_DIR"),
    "/../../../network/crates/foundation/ripdpi-packets/tests/fixtures/quic-initial/coalesced-v1.bin"
));

#[test]
fn split_quic_sni_reselects_the_udp_group_without_moving_the_upstream_port() {
    for (mode, v1, expect_host, cache) in [
        (QuicInitialMode::RouteAndCache, true, true, true),
        (QuicInitialMode::Route, true, true, false),
        (QuicInitialMode::Disabled, true, false, false),
        (QuicInitialMode::RouteAndCache, false, false, false),
    ] {
        let mut scoped = DesyncGroup::new(0);
        scoped.matches.filters.hosts.push("example.com".into());
        let mut config = RuntimeConfig { groups: vec![scoped, DesyncGroup::new(1)], ..Default::default() };
        config.quic.initial_mode = mode;
        config.quic.support_v1 = v1;
        let state = test_runtime_state(config);
        let bind = || UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
        let (client, relay, receiver) = (bind(), bind(), bind());
        receiver.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
        relay.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
        let mut flows = HashMap::new();
        let mut tracker = QuicClientHelloTracker::default();
        let mut pinned = None;
        let mut buffer = [0u8; 2048];
        let mut source = None;
        for (i, piece) in COALESCED.as_chunks::<600>().0.iter().enumerate() {
            let message = encode_socks5_udp_packet(receiver.local_addr().unwrap(), piece);
            client.send_to(&message, relay.local_addr().unwrap()).unwrap();
            receive_and_forward_udp_client_packet(
                &relay,
                &mut buffer,
                &mut pinned,
                UdpClientReceiveConfig {
                    running: Arc::new(AtomicBool::new(true)),
                    control_peer_ip: Ipv4Addr::LOCALHOST.into(),
                    requested_udp_source: client.local_addr().unwrap(),
                    flow_limit: 4,
                    feedback_nonce: None,
                    feedback_budget: new_budget(),
                    last_feedback_id: &mut 0,
                    quic_hellos: &mut tracker,
                },
                &mut flows,
                &state,
                None,
                None,
            )
            .unwrap();
            let (n, from) = receiver.recv_from(&mut buffer).unwrap();
            assert_eq!(&buffer[..n], piece);
            assert_eq!(*source.get_or_insert(from), from);
            let entry = flows.values().next().unwrap();
            let recognized = i == 1 && expect_host;
            assert_eq!(entry.host.as_deref(), recognized.then_some("example.com"));
            assert_eq!(entry.route.group_index, usize::from(!recognized));
            assert_eq!(entry.cache_host, i == 1 && cache);
            assert_eq!(
                entry.session.retry_hello().map(QuicClientHello::host),
                recognized.then_some(b"example.com".as_slice())
            );
        }
        let fallback = bind();
        fallback.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
        let entry = flows.values_mut().next().unwrap();
        entry.target_candidates.push(fallback.local_addr().unwrap());
        assert!(try_advance_udp_preferred_target(&state, None, entry, Instant::now()).unwrap());
        let (n, _) = fallback.recv_from(&mut buffer).unwrap();
        assert_eq!(&buffer[..n], &COALESCED[600..]);
        assert_eq!(entry.route.group_index, usize::from(!expect_host));
    }
}
