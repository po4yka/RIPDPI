use std::collections::HashMap;

use std::time::Instant;

use super::*;

impl RuntimeState {
    pub(in crate::runtime) fn preferred_targets_for_transport(
        &self,
        original_target: SocketAddr,
        host: Option<&str>,
        transport: RuntimeTransportProtocol,
        now_ms: i64,
    ) -> Vec<SocketAddr> {
        let decision = AdaptiveContextPort::preferred_targets(
            self.control.policy_inputs().services,
            self.control.policy_inputs().runtime_context,
            original_target,
            host,
            transport,
            now_ms,
        );
        if decision.suppressed_udp {
            self.control.direct_path().note_udp_suppressed(host, &decision.suppressed_targets, now_ms.max(0) as u64);
        }
        if transport == RuntimeTransportProtocol::Tcp
            && decision.targets == [original_target]
            && let Some(targets) = self.handshake.resolved_domain_targets(original_target, host)
        {
            return targets;
        }
        decision.targets
    }

    pub(in crate::runtime) fn resolved_domain_targets_allowed(&self) -> bool {
        self.listener.is_private_endpoint() && self.handshake.proxy_auth_token().is_some()
    }
    fn local_lookup_allowed(&self) -> bool {
        self.handshake.remote_dns_upstream().is_none() && !self.listener.is_unix()
    }
    #[cfg(test)]
    pub(in crate::runtime) fn resolve_proxy_name(&self, host: &str, _socket_type: SocketType) -> Option<SocketAddr> {
        self.resolve_proxy_name_with_cancellation(host, None)
    }
    pub(in crate::runtime) fn resolve_udp_name_with_cancel(
        &self,
        host: &str,
        should_cancel: &dyn Fn() -> bool,
    ) -> Option<SocketAddr> {
        self.resolve_proxy_name_with_cancellation(host, Some(should_cancel))
    }
    fn resolve_proxy_name_with_cancellation(
        &self,
        host: &str,
        should_cancel: Option<&dyn Fn() -> bool>,
    ) -> Option<SocketAddr> {
        let cancelled = || self.control.shutdown_requested() || should_cancel.is_some_and(|check| check());
        if cancelled() {
            return None;
        }
        if let Some(addresses) = self.control.client_local_addresses(
            host,
            self.handshake.allow_ipv6(),
            self.handshake.resolve_names(),
            self.local_lookup_allowed(),
            &cancelled,
        ) {
            return addresses.into_iter().next().map(|ip| SocketAddr::new(ip, 0));
        }
        let protect_path = self.handshake.protect_path();
        self.control
            .dns_lookup(host, protect_path.as_deref())
            .ok()?
            .first_address(self.handshake.allow_ipv6(), &cancelled)
            .ok()
    }
    pub(in crate::runtime) fn resolve_handshake_name(&self, host: &str, deadline: Instant) -> Option<SocketAddr> {
        self.resolve_proxy_name_with_cancellation(
            host,
            Some(&|| self.control.shutdown_requested() || Instant::now() >= deadline),
        )
    }
}

impl RuntimeState {
    pub(in crate::runtime) fn resolve_tcp_addresses(&self, host: &str, deadline: Instant) -> Vec<IpAddr> {
        let cancelled = || self.control.shutdown_requested() || Instant::now() >= deadline;
        if cancelled() {
            return Vec::new();
        }
        if let Some(addresses) = self.control.client_local_addresses(
            host,
            self.handshake.allow_ipv6(),
            self.handshake.resolve_names(),
            self.local_lookup_allowed(),
            &cancelled,
        ) {
            return addresses;
        }
        self.control
            .dns_lookup(host, self.handshake.protect_path().as_deref())
            .and_then(|lookup| {
                lookup.addresses(self.handshake.allow_ipv6(), deadline, &|| self.control.shutdown_requested())
            })
            .unwrap_or_default()
    }

    pub(in crate::runtime) fn with_domain_candidates(&self, addresses: Vec<SocketAddr>, host: Option<String>) -> Self {
        let mut state = self.clone();
        state.handshake = state.handshake.with_candidates(addresses, host);
        state
    }
}

impl RuntimeState {
    pub(super) fn validate_upstream_socks_auth(config: &RuntimeConfig) -> io::Result<()> {
        let mut policies = HashMap::new();
        for upstream in config.groups.iter().filter_map(|group| group.policy.ext_socks.as_ref()) {
            let auth = upstream.auth.as_ref();
            if policies.insert(upstream.addr, auth).is_some_and(|previous| previous != auth) {
                return Err(io::Error::new(
                    io::ErrorKind::InvalidInput,
                    "conflicting upstream SOCKS authentication policies",
                ));
            }
        }
        Ok(())
    }
}

#[cfg(all(test, not(feature = "loom")))]
mod tests {
    use crate::runtime::state::RuntimeState;
    use crate::runtime::{create_listener, validate_proxy_config};
    use ripdpi_proxy_runtime_adapter::model::config::{RuntimeConfig, UpstreamSocksAuth, UpstreamSocksConfig};
    use std::io;
    use std::net::{SocketAddr, TcpListener};
    use std::sync::Arc;

    fn auth(password: &str) -> Option<UpstreamSocksAuth> {
        Some(UpstreamSocksAuth { username: "session-user".into(), password: password.into() })
    }

    fn config(
        first: Option<UpstreamSocksAuth>,
        second: Option<UpstreamSocksAuth>,
        same_endpoint: bool,
    ) -> RuntimeConfig {
        let mut config = RuntimeConfig::default();
        config.network.listen.listen_port = 0;
        let first_addr = SocketAddr::from(([127, 0, 0, 1], 1081));
        let second_addr = if same_endpoint { first_addr } else { SocketAddr::from(([127, 0, 0, 1], 1082)) };
        let mut group = config.groups[0].clone();
        config.groups[0].policy.ext_socks = Some(UpstreamSocksConfig { addr: first_addr, auth: first });
        group.policy.ext_socks = Some(UpstreamSocksConfig { addr: second_addr, auth: second });
        config.groups.push(group);
        config
    }

    fn conflicting_configs() -> Vec<RuntimeConfig> {
        vec![
            config(auth("first-secret"), auth("other-secret"), true),
            config(
                auth("first-secret"),
                Some(UpstreamSocksAuth { username: "other-user".into(), password: "first-secret".into() }),
                true,
            ),
            config(None, auth("other-secret"), true),
            config(auth("first-secret"), None, true),
        ]
    }

    #[test]
    fn upstream_auth_conflicts_fail_before_listener_bind() {
        let occupied = TcpListener::bind((std::net::Ipv4Addr::LOCALHOST, 0)).expect("occupy listener port");
        for mut config in conflicting_configs() {
            config.network.listen.listen_port = occupied.local_addr().expect("occupied port").port();
            let error = create_listener(&config).expect_err("conflicting listener credentials must fail");
            assert_eq!(error.kind(), io::ErrorKind::InvalidInput);
            assert!(!error.to_string().contains("secret"));
            assert!(!error.to_string().contains("session-user"));
        }
    }

    #[test]
    fn upstream_auth_conflicts_fail_direct_state_creation() {
        for config in conflicting_configs() {
            let result = RuntimeState::new(config, None, Arc::new(ripdpi_ws_tunnel::TelegramWsTransport));
            let error = result.err().expect("conflicting state credentials must fail");
            assert_eq!(error.kind(), io::ErrorKind::InvalidInput);
        }
    }

    #[test]
    fn upstream_auth_allows_consistent_pairs_and_distinct_listeners() {
        for config in [
            config(auth("same-secret"), auth("same-secret"), true),
            config(None, None, true),
            config(auth("first-secret"), auth("other-secret"), false),
            config(None, auth("other-secret"), false),
        ] {
            validate_proxy_config(&config).expect("independent or consistent listener credentials");
        }
    }
}
