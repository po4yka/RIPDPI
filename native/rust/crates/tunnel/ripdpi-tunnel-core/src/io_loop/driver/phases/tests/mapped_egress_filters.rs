use ripdpi_tunnel_intercept::egress::{TunEgressInterceptor, TunPacketInjector};

use super::*;

struct PacketSink(Arc<Mutex<Vec<Vec<u8>>>>);

impl TunPacketInjector for PacketSink {
    fn inject_packet(&mut self, packet: &[u8]) -> io::Result<()> {
        self.0.lock().unwrap().push(packet.to_vec());
        Ok(())
    }
}

#[tokio::test]
async fn cidr_rules_match_mapped_tcp_and_udp_by_their_final_address() {
    let mut state = {
        let _guard = crate::dns::TEST_BINDER_LOCK.lock().unwrap_or_else(PoisonError::into_inner);
        let emitted = Arc::new(Mutex::new(Vec::new()));
        let yaml = "version: 1\nstrategies:\n  - id: scoped\n    match: {hosts: ['198.51.100.0/24', '198.18.0.0/15', '!198.51.100.8/32']}\n    steps: [{type: fake, ttl: 5}, {type: udplen, delta: 4}]";
        let interceptor = TunEgressInterceptor::new(Some(yaml), PacketSink(Arc::clone(&emitted))).unwrap();
        let mut state = test_loop_state(Box::new(interceptor));
        state.active_direct_dns_generation = crate::dns::current_direct_dns_generation();
        let mut cache = crate::dns::DnsCache::new(0xC612_0000, 0xFFFE_0000, 8).unwrap();
        let allowed = Ipv4Addr::new(198, 51, 100, 7);
        let denied = Ipv4Addr::new(198, 51, 100, 8);
        let mapped_allowed = Ipv4Addr::from(cache.find("included.test", u32::from(allowed)).unwrap().0);
        let mapped_denied = Ipv4Addr::from(cache.find("excluded.test", u32::from(denied)).unwrap().0);
        state.dns_cache = Some(cache);

        for (destination, matches) in [
            (mapped_allowed, true),
            (mapped_denied, false),
            (Ipv4Addr::new(198, 19, 255, 254), false),
            (allowed, true),
            (denied, false),
        ] {
            let tcp = build_ipv4_tcp_syn_packet(Ipv4Addr::new(10, 0, 0, 2), destination, 55580, 8443);
            let mut udp = ipv4_udp_packet(55581, 8443, b"udp");
            udp[16..20].copy_from_slice(&destination.octets());
            fill_ipv4_checksum(&mut udp);
            for packet in [tcp, udp] {
                route_tun_packet(&packet, &mut state);
                let sent = std::mem::take(&mut *emitted.lock().unwrap());
                assert_eq!(sent.len(), usize::from(matches), "{destination}, protocol {}", packet[9]);
                if let [copy] = sent.as_slice() {
                    assert_eq!(&copy[16..20], &destination.octets(), "keep the original packet tuple");
                    match packet[9] {
                        6 => assert_eq!(copy[8], 5),
                        17 => assert_eq!(u16::from_be_bytes([copy[24], copy[25]]), 8 + 3 + 4),
                        _ => unreachable!(),
                    }
                }
            }
        }
        state.cancel.cancel();
        state
    };
    state.shutdown().await;
}
