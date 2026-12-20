pub(crate) use ripdpi_proxy_runtime_adapter::model::config::ProxyProtocolMode as RuntimeProxyProtocolMode;
use ripdpi_proxy_runtime_adapter::model::config::{DelayedConnectSettings, ProxyHandshakeSettings};
use ripdpi_proxy_runtime_adapter::model::session::{
    ClientRequest, HttpConnectFailure, HttpConnectHead, ProxyReply, SessionError, SocketType, TargetAddr,
    parse_shadowsocks_target,
};
use std::{io, net::SocketAddr, sync::OnceLock, time::Duration};
#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) struct RuntimeTarget {
    pub(crate) addr: SocketAddr,
    pub(crate) host: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) enum RuntimeClientRequest {
    Socks4Connect(RuntimeTarget),
    Socks5Connect(RuntimeTarget),
    Socks5UdpAssociate(SocketAddr),
    HttpConnect(RuntimeTarget),
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) struct RuntimeSessionError {
    pub(crate) code: u8,
}

fn runtime_client_request(request: ClientRequest) -> RuntimeClientRequest {
    match request {
        ClientRequest::Socks4Connect(target) => {
            RuntimeClientRequest::Socks4Connect(RuntimeTarget { addr: target.addr, host: target.host })
        }
        ClientRequest::Socks5Connect(target) => {
            RuntimeClientRequest::Socks5Connect(RuntimeTarget { addr: target.addr, host: target.host })
        }
        ClientRequest::Socks5UdpAssociate(target) => RuntimeClientRequest::Socks5UdpAssociate(target.addr),
        ClientRequest::HttpConnect(target) => {
            RuntimeClientRequest::HttpConnect(RuntimeTarget { addr: target.addr, host: target.host })
        }
    }
}

fn runtime_session_error(error: SessionError) -> RuntimeSessionError {
    RuntimeSessionError { code: error.code }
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

#[derive(Clone)]
pub(crate) struct HandshakeContext {
    settings: ProxyHandshakeSettings,
    delayed_connect: DelayedConnectSettings,
    domain_candidates: Option<std::sync::Arc<DomainCandidates>>,
}

impl HandshakeContext {
    pub(crate) fn with_candidates(self, addresses: Vec<SocketAddr>, host: Option<String>) -> Self {
        Self {
            domain_candidates: Some(std::sync::Arc::new(DomainCandidates {
                addresses,
                host,
                selected: OnceLock::new(),
            })),
            ..self
        }
    }

    pub(crate) fn new(settings: ProxyHandshakeSettings, delayed_connect: DelayedConnectSettings) -> Self {
        Self { settings, delayed_connect, domain_candidates: None }
    }
}

impl HandshakeContext {
    pub(crate) fn allow_ipv6(&self) -> bool {
        self.settings.session_config.ipv6
    }
    pub(crate) fn resolve_names(&self) -> bool {
        self.settings.session_config.resolve
    }
    pub(crate) fn remote_dns_upstream(&self) -> Option<SocketAddr> {
        self.settings.remote_dns_upstream
    }
    pub(crate) fn remote_dns_connect_timeout(&self) -> Duration {
        self.settings.connect_timeout
    }
    pub(crate) fn proxy_protocol_mode(&self) -> RuntimeProxyProtocolMode {
        self.settings.protocol_mode
    }
    pub(crate) fn transparent_target_allowed(&self, target: SocketAddr) -> bool {
        !matches!(self.proxy_protocol_mode(), RuntimeProxyProtocolMode::Transparent)
            || self.settings.session_config.ipv6
            || target.ip().to_canonical().is_ipv4()
    }
    pub(crate) fn proxy_auth_token(&self) -> Option<&str> {
        self.settings.auth_token.as_deref()
    }
    pub(crate) fn udp_associate_enabled(&self) -> bool {
        self.settings.udp_associate_enabled
    }
    pub(crate) fn protect_path(&self) -> Option<String> {
        self.settings.protect_path.clone()
    }
    pub(crate) fn delayed_connect_enabled(&self) -> bool {
        self.delayed_connect.enabled
    }
    pub(crate) fn delayed_connect_buffer_size(&self) -> usize {
        self.delayed_connect.buffer_size
    }
    pub(crate) fn is_domain_candidate_race(&self, targets: &[SocketAddr]) -> bool {
        self.domain_candidates
            .as_ref()
            .is_some_and(|dns| dns.selected.get().is_none() && targets.len() > 1 && dns.addresses == targets)
    }

    pub(crate) fn note_connected_domain_candidate(&self, target: SocketAddr, raced_without_tfo: bool) {
        if let Some(dns) = &self.domain_candidates {
            let _ = dns.selected.set(ConnectedAddress { target, raced_without_tfo });
        }
    }

    pub(crate) fn domain_connection_started(&self) -> bool {
        self.domain_candidates.as_ref().is_some_and(|dns| dns.selected.get().is_some())
    }

    pub(crate) fn domain_race_disabled_tfo(&self) -> bool {
        self.domain_candidates
            .as_ref()
            .and_then(|dns| dns.selected.get())
            .is_some_and(|winner| winner.raced_without_tfo)
    }

    pub(crate) fn connected_domain_target(&self, original: SocketAddr) -> SocketAddr {
        self.domain_candidates
            .as_ref()
            .filter(|dns| dns.addresses.first() == Some(&original))
            .and_then(|dns| dns.selected.get().map(|winner| &winner.target).filter(|ip| dns.addresses.contains(ip)))
            .copied()
            .unwrap_or(original)
    }

    pub(crate) fn resolved_domain_targets(&self, target: SocketAddr, host: Option<&str>) -> Option<Vec<SocketAddr>> {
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

impl HandshakeContext {
    pub(crate) fn parse_socks4_client_request(
        &self,
        request: &[u8],
        resolve_name: impl Fn(&str) -> Option<SocketAddr>,
    ) -> Result<RuntimeClientRequest, RuntimeSessionError> {
        let resolver = |host: &str, socket_type: SocketType| {
            let _ = socket_type;
            resolve_name(host)
        };
        ClientRequest::parse_socks4(request, self.settings.session_config, &resolver)
            .map(runtime_client_request)
            .map_err(runtime_session_error)
    }
    pub(crate) fn parse_socks5_client_request(
        &self,
        request: &[u8],
        resolve_name: impl Fn(&str) -> Option<SocketAddr>,
    ) -> Result<RuntimeClientRequest, RuntimeSessionError> {
        let resolver = |host: &str, socket_type: SocketType| {
            let _ = socket_type;
            resolve_name(host)
        };
        ClientRequest::parse_socks5(request, SocketType::Stream, self.settings.session_config, &resolver)
            .map(runtime_client_request)
            .map_err(runtime_session_error)
    }
}
pub(crate) fn encode_http_connect_failure(failure: HttpConnectFailure) -> ProxyReply {
    failure.reply()
}
pub(crate) fn parse_http_connect_client_request(
    head: HttpConnectHead<'_>,
    resolve_name: impl Fn(&str) -> Option<SocketAddr>,
) -> Result<RuntimeClientRequest, RuntimeSessionError> {
    let resolver = |host: &str, socket_type: SocketType| {
        let _ = socket_type;
        resolve_name(host)
    };
    head.resolve(&resolver).map(runtime_client_request).map_err(runtime_session_error)
}
impl HandshakeContext {
    pub(crate) fn parse_shadowsocks_target(
        &self,
        request: &[u8],
        mut resolve_name: impl FnMut(&str) -> Option<SocketAddr>,
    ) -> io::Result<Option<(TargetAddr, usize)>> {
        parse_shadowsocks_target(request, self.settings.shadowsocks_target_policy, |host, socket_type| {
            let _ = socket_type;
            resolve_name(host)
        })
    }
}
