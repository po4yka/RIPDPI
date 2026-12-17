use std::collections::HashMap;
use std::io::Write;
use std::sync::OnceLock;
use std::time::Instant;

use super::*;

#[derive(Clone)]
pub(super) struct HandshakeContext {
    settings: ProxyHandshakeSettings,
    delayed_connect: DelayedConnectSettings,
    domain_candidates: Option<std::sync::Arc<DomainCandidates>>,
}

impl HandshakeContext {
    pub(super) fn new(settings: ProxyHandshakeSettings, delayed_connect: DelayedConnectSettings) -> Self {
        Self { settings, delayed_connect, domain_candidates: None }
    }
}

/// RFC 1929 sub-negotiation version.
const UPSTREAM_SOCKS_USERPASS_VERSION: u8 = 0x01;

#[derive(Debug)]
struct UpstreamSocksReplyError(u8);

impl std::fmt::Display for UpstreamSocksReplyError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(formatter, "upstream SOCKS CONNECT failed with REP={:#04x}", self.0)
    }
}

impl std::error::Error for UpstreamSocksReplyError {}

impl RuntimeState {
    pub(in crate::runtime) fn remote_dns_upstream(&self) -> Option<SocketAddr> {
        self.handshake.settings.remote_dns_upstream
    }
    pub(in crate::runtime) fn remote_dns_connect_timeout(&self) -> Duration {
        self.handshake.settings.connect_timeout
    }
    pub(in crate::runtime) fn proxy_protocol_mode(&self) -> RuntimeProxyProtocolMode {
        match self.handshake.settings.protocol_mode {
            ProxyProtocolMode::Transparent => RuntimeProxyProtocolMode::Transparent,
            ProxyProtocolMode::HttpConnect => RuntimeProxyProtocolMode::HttpConnect,
            ProxyProtocolMode::Mixed { shadowsocks_enabled } => RuntimeProxyProtocolMode::Mixed { shadowsocks_enabled },
            ProxyProtocolMode::BytePrefixed { shadowsocks_enabled } => {
                RuntimeProxyProtocolMode::BytePrefixed { shadowsocks_enabled }
            }
        }
    }
    pub(in crate::runtime) fn transparent_target_allowed(&self, target: SocketAddr) -> bool {
        !matches!(self.proxy_protocol_mode(), RuntimeProxyProtocolMode::Transparent)
            || self.handshake.settings.session_config.ipv6
            || target.ip().to_canonical().is_ipv4()
    }
    pub(in crate::runtime) fn proxy_auth_token(&self) -> Option<&str> {
        self.handshake.settings.auth_token.as_deref()
    }
    pub(in crate::runtime) fn resolved_domain_targets_allowed(&self) -> bool {
        self.listener_is_private_endpoint() && self.proxy_auth_token().is_some()
    }
    fn local_lookup_allowed(&self) -> bool {
        self.remote_dns_upstream().is_none() && !self.listener_is_unix()
    }
    pub(in crate::runtime) fn udp_associate_enabled(&self) -> bool {
        self.handshake.settings.udp_associate_enabled
    }
    pub(in crate::runtime) fn handshake_protect_path(&self) -> Option<String> {
        self.handshake.settings.protect_path.clone()
    }
    pub(in crate::runtime) fn delayed_connect_enabled(&self) -> bool {
        self.handshake.delayed_connect.enabled
    }
    pub(in crate::runtime) fn delayed_connect_buffer_size(&self) -> usize {
        self.handshake.delayed_connect.buffer_size
    }
    pub(in crate::runtime) fn encode_upstream_socks_connect(target: SocketAddr) -> Vec<u8> {
        encode_upstream_socks_connect(target)
    }
    pub(in crate::runtime) fn read_upstream_socks_reply(reader: &mut impl Read) -> io::Result<Vec<u8>> {
        read_upstream_socks_reply(reader)
    }
    /// RFC 1928 method negotiation with the upstream SOCKS5 listener at `upstream`, followed by the RFC 1929
    /// username/password exchange when the configuration carries that listener's credentials. Only the
    /// method that matches the configuration is offered, so a listener that requires credentials never
    /// downgrades to NO-AUTH. The TCP CONNECT and UDP ASSOCIATE paths share this handshake.
    pub(in crate::runtime) fn negotiate_upstream_socks_auth<S: Read + Write>(
        &self,
        stream: &mut S,
        upstream: SocketAddr,
    ) -> io::Result<()> {
        let auth = self.upstream_socks_auth(upstream);
        let method = if auth.is_some() { S_AUTH_USERPASS } else { S_AUTH_NONE };
        stream.write_all(&[S_VER5, 1, method])?;
        let mut selected = [0u8; 2];
        stream.read_exact(&mut selected)?;
        if selected != [S_VER5, method] {
            return Err(io::Error::new(io::ErrorKind::PermissionDenied, "upstream socks auth failed"));
        }
        let Some(auth) = auth else {
            return Ok(());
        };
        let field_len = |value: &str| {
            u8::try_from(value.len())
                .ok()
                .filter(|len| *len > 0)
                .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "upstream socks credential length"))
        };
        let username_len = field_len(&auth.username)?;
        let password_len = field_len(&auth.password)?;
        let mut request = Vec::with_capacity(3 + auth.username.len() + auth.password.len());
        request.extend_from_slice(&[UPSTREAM_SOCKS_USERPASS_VERSION, username_len]);
        request.extend_from_slice(auth.username.as_bytes());
        request.push(password_len);
        request.extend_from_slice(auth.password.as_bytes());
        stream.write_all(&request)?;
        let mut status = [0u8; 2];
        stream.read_exact(&mut status)?;
        if status != [UPSTREAM_SOCKS_USERPASS_VERSION, 0x00] {
            return Err(io::Error::new(io::ErrorKind::PermissionDenied, "upstream socks auth failed"));
        }
        Ok(())
    }
    pub(in crate::runtime) fn upstream_socks_connect_succeeded(reply: &[u8]) -> bool {
        reply.first().copied() == Some(S_VER5) && reply.get(1) == Some(&0) && reply.get(2) == Some(&0)
    }
    pub(in crate::runtime) fn upstream_socks_connect_error(reply: &[u8]) -> io::Error {
        let code = reply.get(1).copied().unwrap_or(S_ER_GEN);
        if reply.first().copied() != Some(S_VER5) || reply.get(2) != Some(&0) || !(1..=8).contains(&code) {
            return io::Error::new(io::ErrorKind::InvalidData, "invalid upstream SOCKS CONNECT reply");
        }
        let kind = match code {
            2 => io::ErrorKind::PermissionDenied,
            3 => io::ErrorKind::NetworkUnreachable,
            4 => io::ErrorKind::HostUnreachable,
            5 => io::ErrorKind::ConnectionRefused,
            _ => io::ErrorKind::Other,
        };
        io::Error::new(kind, UpstreamSocksReplyError(code))
    }
    pub(in crate::runtime) fn socks5_reply_code_for_error(error: &io::Error) -> u8 {
        error
            .get_ref()
            .and_then(|source| source.downcast_ref::<UpstreamSocksReplyError>())
            .map_or_else(|| Self::socks5_reply_code_for_kind(error.kind()), |reply| reply.0)
    }
    /// Maps a connect failure [`io::ErrorKind`] to the RFC 1928 §6 SOCKS5 reply
    /// (`REP`) code. Local deadlines do not prove IP TTL expiration.
    pub(in crate::runtime) fn socks5_reply_code_for_kind(kind: io::ErrorKind) -> u8 {
        match kind {
            io::ErrorKind::ConnectionRefused => S_ER_CONN,
            io::ErrorKind::HostUnreachable => S_ER_HOST,
            io::ErrorKind::NetworkUnreachable => S_ER_NET,
            _ => S_ER_GEN,
        }
    }
    pub(in crate::runtime) fn socks5_auth_selection(auth_token: Option<&str>, methods: &[u8]) -> ([u8; 2], bool) {
        let method = if auth_token.is_some() {
            if methods.contains(&S_AUTH_USERPASS) { S_AUTH_USERPASS } else { S_AUTH_BAD }
        } else if methods.contains(&S_AUTH_NONE) {
            S_AUTH_NONE
        } else {
            S_AUTH_BAD
        };
        ([S_VER5, method], method != S_AUTH_BAD)
    }
    pub(in crate::runtime) fn is_socks5_version(version: u8) -> bool {
        version == S_VER5
    }
    pub(in crate::runtime) fn socks5_command_unsupported_code() -> u8 {
        S_ER_CMD
    }
    pub(in crate::runtime) fn socks5_general_failure_code() -> u8 {
        S_ER_GEN
    }
    pub(in crate::runtime) fn socks5_fixed_address_tail_len(address_type: u8) -> Option<usize> {
        match address_type {
            S_ATP_I4 => Some(6),
            S_ATP_I6 => Some(18),
            _ => None,
        }
    }
    pub(in crate::runtime) fn is_socks5_domain_address_type(address_type: u8) -> bool {
        address_type == 0x03
    }
    pub(in crate::runtime) fn is_socks5_resolved_domain_address_type(address_type: u8) -> bool {
        // RIPDPI-private local TUN -> proxy address type; see ripdpi-session.
        address_type == 0x05
    }
    pub(in crate::runtime) fn encode_socks4_reply(granted: bool) -> ProxyReply {
        ProxyReply::socks4(granted)
    }
    pub(in crate::runtime) fn encode_socks5_reply(code: u8, addr: SocketAddr) -> ProxyReply {
        ProxyReply::socks5(code, addr)
    }
    pub(in crate::runtime) fn encode_http_connect_reply(success: bool) -> ProxyReply {
        ProxyReply::http_connect(success)
    }
    pub(in crate::runtime) fn encode_http_connect_failure(failure: HttpConnectFailure) -> ProxyReply {
        failure.reply()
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
        let cancelled = || self.shutdown_requested() || should_cancel.is_some_and(|check| check());
        if cancelled() {
            return None;
        }
        let session_config = self.handshake.settings.session_config;
        if let Some(addresses) = self.client_local_addresses(
            host,
            session_config.ipv6,
            session_config.resolve,
            self.local_lookup_allowed(),
            &cancelled,
        ) {
            return addresses.into_iter().next().map(|ip| SocketAddr::new(ip, 0));
        }
        let protect_path = self.handshake_protect_path();
        self.dns_lookup(host, protect_path.as_deref()).ok()?.first_address(session_config.ipv6, &cancelled).ok()
    }
    pub(in crate::runtime) fn resolve_handshake_name(&self, host: &str, deadline: Instant) -> Option<SocketAddr> {
        self.resolve_proxy_name_with_cancellation(
            host,
            Some(&|| self.shutdown_requested() || Instant::now() >= deadline),
        )
    }
    pub(in crate::runtime) fn parse_socks4_client_request(
        &self,
        request: &[u8],
        resolve_name: impl Fn(&str) -> Option<SocketAddr>,
    ) -> Result<RuntimeClientRequest, RuntimeSessionError> {
        let resolver = |host: &str, socket_type: SocketType| {
            let _ = socket_type;
            resolve_name(host)
        };
        ClientRequest::parse_socks4(request, self.handshake.settings.session_config, &resolver)
            .map(runtime_client_request)
            .map_err(runtime_session_error)
    }
    pub(in crate::runtime) fn parse_socks5_client_request(
        &self,
        request: &[u8],
        resolve_name: impl Fn(&str) -> Option<SocketAddr>,
    ) -> Result<RuntimeClientRequest, RuntimeSessionError> {
        let resolver = |host: &str, socket_type: SocketType| {
            let _ = socket_type;
            resolve_name(host)
        };
        ClientRequest::parse_socks5(request, SocketType::Stream, self.handshake.settings.session_config, &resolver)
            .map(runtime_client_request)
            .map_err(runtime_session_error)
    }
    pub(in crate::runtime) fn parse_http_connect_client_request(
        head: HttpConnectHead<'_>,
        resolve_name: impl Fn(&str) -> Option<SocketAddr>,
    ) -> Result<RuntimeClientRequest, RuntimeSessionError> {
        let resolver = |host: &str, socket_type: SocketType| {
            let _ = socket_type;
            resolve_name(host)
        };
        head.resolve(&resolver).map(runtime_client_request).map_err(runtime_session_error)
    }
    pub(in crate::runtime) fn parse_shadowsocks_target(
        &self,
        request: &[u8],
        mut resolve_name: impl FnMut(&str) -> Option<SocketAddr>,
    ) -> io::Result<Option<(TargetAddr, usize)>> {
        parse_shadowsocks_target(request, self.handshake.settings.shadowsocks_target_policy, |host, socket_type| {
            let _ = socket_type;
            resolve_name(host)
        })
    }
}

struct DomainCandidates {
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
        let config = self.handshake.settings.session_config;
        if let Some(addresses) =
            self.client_local_addresses(host, config.ipv6, config.resolve, self.local_lookup_allowed(), &cancelled)
        {
            return addresses;
        }
        self.dns_lookup(host, self.handshake_protect_path().as_deref())
            .and_then(|lookup| lookup.addresses(config.ipv6, deadline, &|| self.shutdown_requested()))
            .unwrap_or_default()
    }

    pub(in crate::runtime) fn with_domain_candidates(&self, addresses: Vec<SocketAddr>, host: Option<String>) -> Self {
        let mut state = self.clone();
        state.handshake.domain_candidates =
            Some(std::sync::Arc::new(DomainCandidates { addresses, host, selected: OnceLock::new() }));
        state
    }

    pub(in crate::runtime) fn is_domain_candidate_race(&self, targets: &[SocketAddr]) -> bool {
        self.handshake
            .domain_candidates
            .as_ref()
            .is_some_and(|dns| dns.selected.get().is_none() && targets.len() > 1 && dns.addresses == targets)
    }

    pub(in crate::runtime) fn note_connected_domain_candidate(&self, target: SocketAddr, raced_without_tfo: bool) {
        if let Some(dns) = &self.handshake.domain_candidates {
            let _ = dns.selected.set(ConnectedAddress { target, raced_without_tfo });
        }
    }

    pub(in crate::runtime) fn domain_connection_started(&self) -> bool {
        self.handshake.domain_candidates.as_ref().is_some_and(|dns| dns.selected.get().is_some())
    }

    pub(in crate::runtime) fn domain_race_disabled_tfo(&self) -> bool {
        self.handshake
            .domain_candidates
            .as_ref()
            .and_then(|dns| dns.selected.get())
            .is_some_and(|winner| winner.raced_without_tfo)
    }

    pub(in crate::runtime) fn connected_domain_target(&self, original: SocketAddr) -> SocketAddr {
        self.handshake
            .domain_candidates
            .as_ref()
            .filter(|dns| dns.addresses.first() == Some(&original))
            .and_then(|dns| dns.selected.get().map(|winner| &winner.target).filter(|ip| dns.addresses.contains(ip)))
            .copied()
            .unwrap_or(original)
    }

    pub(super) fn resolved_domain_targets(&self, target: SocketAddr, host: Option<&str>) -> Option<Vec<SocketAddr>> {
        let dns = self.handshake.domain_candidates.as_ref()?;
        if dns.addresses.first() != Some(&target) || host != dns.host.as_deref() {
            return None;
        }
        if let Some(winner) = dns.selected.get() {
            return dns.addresses.contains(&winner.target).then(|| vec![winner.target]);
        }
        Some(dns.addresses.clone())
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
