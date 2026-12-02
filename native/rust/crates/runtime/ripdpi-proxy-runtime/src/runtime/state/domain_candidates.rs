use super::{RuntimeState, handshake::resolve_localhost};
use ripdpi_proxy_runtime_adapter::ws_bootstrap::resolve_host_candidates_via_encrypted_dns_with_cancel;
use std::net::{IpAddr, SocketAddr};
use std::sync::{Arc, OnceLock};
use std::time::Instant;

pub(super) struct DomainCandidates {
    addresses: Vec<SocketAddr>,
    host: Option<String>,
    selected: OnceLock<ConnectedAddress>,
}

struct ConnectedAddress {
    target: SocketAddr,
    raced_without_tfo: bool,
}

impl RuntimeState {
    pub(in crate::runtime) fn resolve_tcp_addresses(&self, host: &str, deadline: Instant) -> Vec<IpAddr> {
        let cancelled = || self.shutdown_requested() || Instant::now() >= deadline;
        if cancelled() {
            return Vec::new();
        }
        let config = self.handshake_settings.session_config;
        if let Ok(ip) = host.parse() {
            return vec![ip];
        }
        if let Some(local) = resolve_localhost(host, config.ipv6) {
            return vec![local.ip()];
        }
        if !config.resolve {
            return Vec::new();
        }
        resolve_host_candidates_via_encrypted_dns_with_cancel(
            host,
            self.runtime_context.as_ref(),
            self.handshake_protect_path().as_deref(),
            config.ipv6,
            deadline,
            &|| self.shutdown_requested(),
        )
        .unwrap_or_default()
    }

    pub(in crate::runtime) fn with_domain_candidates(&self, addresses: Vec<SocketAddr>, host: Option<String>) -> Self {
        Self {
            domain_candidates: Some(Arc::new(DomainCandidates { addresses, host, selected: OnceLock::new() })),
            ..self.clone()
        }
    }

    pub(in crate::runtime) fn is_domain_candidate_race(&self, targets: &[SocketAddr]) -> bool {
        self.domain_candidates
            .as_ref()
            .is_some_and(|dns| dns.selected.get().is_none() && targets.len() > 1 && dns.addresses == targets)
    }

    pub(in crate::runtime) fn note_connected_domain_candidate(&self, target: SocketAddr, raced_without_tfo: bool) {
        if let Some(dns) = &self.domain_candidates {
            let _ = dns.selected.set(ConnectedAddress { target, raced_without_tfo });
        }
    }

    pub(in crate::runtime) fn domain_connection_started(&self) -> bool {
        self.domain_candidates.as_ref().is_some_and(|dns| dns.selected.get().is_some())
    }

    pub(in crate::runtime) fn domain_race_disabled_tfo(&self) -> bool {
        self.domain_candidates
            .as_ref()
            .and_then(|dns| dns.selected.get())
            .is_some_and(|winner| winner.raced_without_tfo)
    }

    pub(in crate::runtime) fn connected_domain_target(&self, original: SocketAddr) -> SocketAddr {
        self.domain_candidates
            .as_ref()
            .filter(|dns| dns.addresses.first() == Some(&original))
            .and_then(|dns| dns.selected.get().map(|winner| &winner.target).filter(|ip| dns.addresses.contains(ip)))
            .copied()
            .unwrap_or(original)
    }

    pub(super) fn resolved_domain_targets(&self, target: SocketAddr, host: Option<&str>) -> Option<Vec<SocketAddr>> {
        let dns = self.domain_candidates.as_ref()?;
        if dns.addresses.first() != Some(&target) || host != dns.host.as_deref() {
            return None;
        }
        if let Some(winner) = dns.selected.get() {
            return dns.addresses.contains(&winner.target).then(|| vec![winner.target]);
        }
        Some(dns.addresses.clone())
    }
}
