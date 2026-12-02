use super::{ClientSlotGuard, HANDSHAKE_TIMEOUT, RuntimeState};
use std::io;
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr};
use std::sync::mpsc::{self, RecvTimeoutError};
use std::time::{Duration, Instant};

fn in_zone(host: &str, zone: &str) -> bool {
    host.len() >= zone.len()
        && host.as_bytes()[host.len() - zone.len()..].eq_ignore_ascii_case(zone.as_bytes())
        && (host.len() == zone.len() || host.as_bytes()[host.len() - zone.len() - 1] == b'.')
}

fn is_private_name(host: &str) -> bool {
    let host = host.trim_end_matches('.');
    !host.contains('.')
        || ["localhost", "local", "localdomain", "lan", "home", "home.arpa", "corp", "internal", "intranet", "private"]
            .iter()
            .any(|zone| in_zone(host, zone))
}

impl RuntimeState {
    fn uses_selected_network_dns(&self) -> bool {
        cfg!(target_os = "android")
            || self.control.as_ref().is_some_and(|control| control.local_name_resolver().is_some())
    }

    pub(super) fn require_public_name(&self, host: &str) -> io::Result<()> {
        if self.uses_selected_network_dns() && is_private_name(host) {
            return Err(io::Error::new(
                io::ErrorKind::PermissionDenied,
                "private hostname requires selected-network DNS",
            ));
        }
        Ok(())
    }

    pub(super) fn client_local_addresses(
        &self,
        host: &str,
        ipv6: bool,
        resolve: bool,
        cancelled: &dyn Fn() -> bool,
    ) -> Option<Vec<IpAddr>> {
        if let Ok(ip) = host.parse() {
            return Some(vec![ip]);
        }
        let name = host.strip_suffix('.').unwrap_or(host);
        if in_zone(name, "localhost") {
            return Some(vec![if ipv6 { Ipv6Addr::LOCALHOST.into() } else { Ipv4Addr::LOCALHOST.into() }]);
        }
        if !resolve {
            return Some(Vec::new());
        }
        if !self.uses_selected_network_dns() || !is_private_name(host) {
            return None;
        }
        let valid = !name.is_empty()
            && name.len() <= 253
            && name.split('.').all(|label| {
                !label.is_empty()
                    && label.len() <= 63
                    && label.bytes().all(|b| b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_'))
            });
        if !valid || self.remote_dns_upstream().is_some() || self.listener_is_unix() {
            return Some(Vec::new());
        }
        Some(self.lookup_on_selected_network(host, ipv6, cancelled).unwrap_or_default())
    }

    fn lookup_on_selected_network(&self, host: &str, ipv6: bool, cancelled: &dyn Fn() -> bool) -> Option<Vec<IpAddr>> {
        let resolver = self.control.as_ref()?.local_name_resolver()?;
        let slot = ClientSlotGuard::acquire(self.local_lookups.clone(), 4)?;
        let (tx, rx) = mpsc::sync_channel(1);
        let host = host.to_owned();
        let deadline = Instant::now() + HANDSHAKE_TIMEOUT;
        std::thread::Builder::new()
            .name("ripdpi-local-dns".into())
            .spawn(move || {
                let _slot = slot;
                let _ = tx.send(resolver(&host));
            })
            .ok()?;
        while !cancelled() && Instant::now() < deadline {
            match rx.recv_timeout(Duration::from_millis(20)) {
                Ok(addresses) if !cancelled() && Instant::now() < deadline => {
                    let mut usable = Vec::new();
                    for ip in addresses {
                        if (ipv6 || ip.is_ipv4()) && !usable.contains(&ip) {
                            usable.push(ip);
                        }
                    }
                    return Some(usable);
                }
                Err(RecvTimeoutError::Timeout) => {}
                _ => break,
            }
        }
        None
    }
}

#[cfg(all(test, not(feature = "loom")))]
mod tests {
    use super::*;
    use crate::runtime::state::{EmbeddedProxyControl, RuntimeConfig};
    use std::sync::Arc;

    #[test]
    fn private_zones_require_matching_labels() {
        for host in ["printer", "a.HoMe.ArPa.", "HOME.ARPA", "nas.LOCAL", "a.localdomain", "inside.CORP", "LOCALHOST."]
        {
            assert!(is_private_name(host), "{host}");
        }
        for host in ["public.example.", "nothome.arpa", "x.internal.example", "examplelocal.net"] {
            assert!(!is_private_name(host), "{host}");
        }
    }

    #[test]
    fn tcp_and_udp_use_current_answers_and_never_use_public_dns_for_private_names() {
        use std::sync::atomic::{AtomicUsize, Ordering};
        let visits = Arc::new(AtomicUsize::new(0));
        let counter = visits.clone();
        let control = EmbeddedProxyControl::new(None).with_local_name_resolver(Arc::new(move |host| {
            counter.fetch_add(1, Ordering::Relaxed);
            if host == "printer" {
                vec![Ipv6Addr::LOCALHOST.into(), Ipv4Addr::new(192, 0, 2, 47).into()]
            } else {
                Vec::new()
            }
        }));
        let mut config = RuntimeConfig::default();
        config.network.resolve = true;
        config.network.ipv6 = false;
        let state = RuntimeState::test_with_control(config, Arc::new(control));
        let expected: IpAddr = Ipv4Addr::new(192, 0, 2, 47).into();
        assert_eq!(state.resolve_tcp_addresses("printer", Instant::now() + HANDSHAKE_TIMEOUT), [expected]);
        assert_eq!(state.resolve_udp_name_with_cancel("printer", &|| false).unwrap().ip(), expected);
        assert!(state.resolve_udp_name_with_cancel("absent.HOME.ARPA.", &|| false).is_none());
        assert_eq!(visits.load(Ordering::Relaxed), 3);
        assert!(state.dns_lookup("printer", None).is_err());
        assert!(state.encrypted_dns_ip_answers_for_host("absent.HOME.ARPA.").is_err());
        assert!(state.check_remote_domain_policy("printer", 80).is_err());
        assert_eq!(
            state.resolve_udp_name_with_cancel("printer.localhost.", &|| false).unwrap().ip(),
            Ipv4Addr::LOCALHOST
        );
        assert_eq!(state.resolve_tcp_addresses("192.0.2.47", Instant::now() + HANDSHAKE_TIMEOUT), [expected]);
        assert_eq!(visits.load(Ordering::Relaxed), 3);
    }

    #[test]
    fn cancellation_drops_the_pending_answer_without_waiting_for_the_platform_resolver() {
        use std::sync::{Mutex, mpsc};
        let (started, entered) = mpsc::channel();
        let (resume, wait) = mpsc::channel();
        let wait = Mutex::new(wait);
        let control = EmbeddedProxyControl::new(None).with_local_name_resolver(Arc::new(move |_| {
            started.send(()).unwrap();
            wait.lock().unwrap().recv_timeout(Duration::from_secs(4)).unwrap();
            vec![Ipv4Addr::LOCALHOST.into()]
        }));
        let mut config = RuntimeConfig::default();
        config.network.resolve = true;
        let state = RuntimeState::test_with_control(config, Arc::new(control));
        let result = state.resolve_udp_name_with_cancel("printer", &|| entered.try_recv().is_ok());
        assert!(result.is_none());
        resume.send(()).unwrap();
    }
}
