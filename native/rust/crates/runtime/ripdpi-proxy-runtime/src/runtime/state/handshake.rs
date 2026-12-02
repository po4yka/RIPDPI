use std::io::Write;
use std::time::Instant;

use super::*;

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
        self.handshake_settings.remote_dns_upstream
    }
    pub(in crate::runtime) fn remote_dns_connect_timeout(&self) -> Duration {
        self.handshake_settings.connect_timeout
    }
    pub(in crate::runtime) fn check_remote_domain_policy(&self, host: &str, port: u16) -> io::Result<()> {
        let action = self.destination_routing.evaluate_unresolved(
            host,
            port,
            self.geo_matcher.as_deref().map(|g| g as &dyn GeoMatcher),
        );
        if action != DestinationEgress::Tunneled {
            return Err(io::Error::new(
                io::ErrorKind::PermissionDenied,
                "Tor domain requires a tunneled route without unresolved IP rules",
            ));
        }
        Ok(())
    }

    pub(in crate::runtime) fn proxy_protocol_mode(&self) -> RuntimeProxyProtocolMode {
        match self.handshake_settings.protocol_mode {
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
            || self.handshake_settings.session_config.ipv6
            || target.ip().to_canonical().is_ipv4()
    }
    pub(in crate::runtime) fn proxy_auth_token(&self) -> Option<&str> {
        self.handshake_settings.auth_token.as_deref()
    }
    pub(in crate::runtime) fn udp_associate_enabled(&self) -> bool {
        self.handshake_settings.udp_associate_enabled
    }
    pub(in crate::runtime) fn handshake_protect_path(&self) -> Option<String> {
        self.handshake_settings.protect_path.clone()
    }
    pub(in crate::runtime) fn delayed_connect_enabled(&self) -> bool {
        self.delayed_connect_settings.enabled
    }
    pub(in crate::runtime) fn delayed_connect_buffer_size(&self) -> usize {
        self.delayed_connect_settings.buffer_size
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
        let auth = self.route_connect_settings.upstream_socks_auth(upstream);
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
    pub(in crate::runtime) fn resolved_domain_targets_allowed(&self) -> bool {
        self.listener_bound_to_loopback()
            && (self.listener_is_unix() || self.listener_settings.bind_addr.port() == 0)
            && self.handshake_settings.auth_token.is_some()
    }
    pub(in crate::runtime) fn encode_socks4_reply(granted: bool) -> ProxyReply {
        encode_socks4_reply(granted)
    }
    pub(in crate::runtime) fn encode_socks5_reply(code: u8, addr: SocketAddr) -> ProxyReply {
        encode_socks5_reply(code, addr)
    }
    pub(in crate::runtime) fn encode_http_connect_reply(success: bool) -> ProxyReply {
        encode_http_connect_reply(success)
    }
    pub(in crate::runtime) fn encode_http_connect_failure(failure: HttpConnectFailure) -> ProxyReply {
        encode_http_connect_failure(failure)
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
        use std::net::IpAddr;

        if should_cancel.is_some_and(|cancelled| cancelled()) {
            return None;
        }
        if let Ok(ip) = host.parse::<IpAddr>() {
            return Some(SocketAddr::new(ip, 0));
        }

        let session_config = self.handshake_settings.session_config;
        if let Some(loopback) = resolve_localhost(host, session_config.ipv6) {
            return Some(loopback);
        }
        if !session_config.resolve {
            return None;
        }

        let protect_path = self.handshake_protect_path();
        match should_cancel {
            Some(cancelled) => runtime_resolve_host_via_encrypted_dns_with_cancel(
                host,
                self.runtime_context.as_ref(),
                protect_path.as_deref(),
                session_config.ipv6,
                cancelled,
            ),
            None => self.resolve_encrypted_dns_host(host, protect_path.as_deref(), session_config.ipv6),
        }
        .ok()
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
        parse_socks4_request(request, self.handshake_settings.session_config, &resolver)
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
        parse_socks5_request(request, SocketType::Stream, self.handshake_settings.session_config, &resolver)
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
        parse_shadowsocks_target(request, self.handshake_settings.shadowsocks_target_policy, |host, socket_type| {
            let _ = socket_type;
            resolve_name(host)
        })
    }
}

pub(super) fn resolve_localhost(host: &str, ipv6_enabled: bool) -> Option<SocketAddr> {
    use std::net::{IpAddr, Ipv4Addr, Ipv6Addr};

    if !host.eq_ignore_ascii_case("localhost") && !host.eq_ignore_ascii_case("localhost.") {
        return None;
    }

    let ip = if ipv6_enabled { IpAddr::V6(Ipv6Addr::LOCALHOST) } else { IpAddr::V4(Ipv4Addr::LOCALHOST) };
    Some(SocketAddr::new(ip, 0))
}
