use std::net::SocketAddr;

use ripdpi_proxy_runtime_adapter::model::config::{
    DesyncGroup, RelayGroupSettings, RotationPolicy, RuntimeTimeoutSettings,
};
use ripdpi_proxy_runtime_adapter::model::decision::{
    ConnectionRoute, RetrySelectionPenalty, RouteAdvance, TransportProtocol,
};
use ripdpi_proxy_runtime_adapter::model::session::{
    ClientRequest, FirstOutboundPayloadPolicy, OutboundPayloadInfo, OutboundProgress, SessionError, SessionState,
    classify_first_outbound_payload,
};

pub(in crate::runtime) type RuntimeConnectionRoute = ConnectionRoute;
pub(in crate::runtime) type RuntimeRetrySelectionPenalty = RetrySelectionPenalty;
pub(in crate::runtime) type RuntimeRouteAdvance<'a> = RouteAdvance<'a>;
pub(in crate::runtime) type RuntimeTransportProtocol = TransportProtocol;
pub(in crate::runtime::state) fn runtime_classify_first_outbound_payload(
    policy: &FirstOutboundPayloadPolicy,
    payload: &[u8],
) -> OutboundPayloadInfo {
    classify_first_outbound_payload(policy, payload)
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(in crate::runtime) enum RuntimeProxyProtocolMode {
    Transparent,
    HttpConnect,
    Mixed { shadowsocks_enabled: bool },
    BytePrefixed { shadowsocks_enabled: bool },
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub(in crate::runtime) struct RuntimeTarget {
    pub(in crate::runtime) addr: SocketAddr,
    pub(in crate::runtime) host: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub(in crate::runtime) enum RuntimeClientRequest {
    Socks4Connect(RuntimeTarget),
    Socks5Connect(RuntimeTarget),
    Socks5UdpAssociate(SocketAddr),
    HttpConnect(RuntimeTarget),
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(in crate::runtime) struct RuntimeSessionError {
    pub(in crate::runtime) code: u8,
}

#[derive(Clone)]
pub(in crate::runtime) struct RuntimeSessionState(pub(in crate::runtime) SessionState);

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(in crate::runtime) struct RuntimeOutboundProgress {
    pub(in crate::runtime) round: u32,
    pub(in crate::runtime) payload_size: usize,
    pub(in crate::runtime) stream_start: usize,
    pub(in crate::runtime) stream_end: usize,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(in crate::runtime) struct RuntimeRelayTimeouts {
    pub(in crate::runtime) freeze_window_ms: u32,
    pub(in crate::runtime) freeze_min_bytes: u32,
    pub(in crate::runtime) freeze_max_stalls: u32,
}

pub(in crate::runtime) type RuntimeRelayRotationSeed = (DesyncGroup, RotationPolicy);

#[derive(Clone)]
pub(in crate::runtime) struct RuntimeRelayGroupSettings {
    inner: RelayGroupSettings,
}

impl RuntimeRelayGroupSettings {
    pub(in crate::runtime::state) fn from_adapter(inner: RelayGroupSettings) -> Self {
        Self { inner }
    }

    pub(in crate::runtime) fn drop_sack(&self) -> bool {
        self.inner.drop_sack
    }

    pub(in crate::runtime) fn timeouts(&self) -> RuntimeRelayTimeouts {
        runtime_relay_timeouts(self.inner.timeouts)
    }
}

pub(in crate::runtime::state) fn runtime_relay_timeouts(settings: RuntimeTimeoutSettings) -> RuntimeRelayTimeouts {
    RuntimeRelayTimeouts {
        freeze_window_ms: settings.freeze_window_ms,
        freeze_min_bytes: settings.freeze_min_bytes,
        freeze_max_stalls: settings.freeze_max_stalls,
    }
}

impl RuntimeRelayTimeouts {
    pub(in crate::runtime) fn into_adapter(self) -> RuntimeTimeoutSettings {
        RuntimeTimeoutSettings {
            freeze_window_ms: self.freeze_window_ms,
            freeze_min_bytes: self.freeze_min_bytes,
            freeze_max_stalls: self.freeze_max_stalls,
            ..RuntimeTimeoutSettings::default()
        }
    }
}

pub(in crate::runtime::state) fn runtime_client_request(request: ClientRequest) -> RuntimeClientRequest {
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

pub(in crate::runtime::state) fn runtime_session_error(error: SessionError) -> RuntimeSessionError {
    RuntimeSessionError { code: error.code }
}

pub(in crate::runtime::state) fn runtime_outbound_progress(progress: OutboundProgress) -> RuntimeOutboundProgress {
    RuntimeOutboundProgress {
        round: progress.round,
        payload_size: progress.payload_size,
        stream_start: progress.stream_start,
        stream_end: progress.stream_end,
    }
}

impl RuntimeOutboundProgress {
    pub(in crate::runtime) fn into_adapter(self) -> OutboundProgress {
        OutboundProgress {
            round: self.round,
            payload_size: self.payload_size,
            stream_start: self.stream_start,
            stream_end: self.stream_end,
        }
    }
}
