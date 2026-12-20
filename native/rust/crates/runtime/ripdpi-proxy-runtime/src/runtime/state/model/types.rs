use ripdpi_proxy_runtime_adapter::model::session::{
    FirstOutboundPayloadPolicy, OutboundPayloadInfo, OutboundProgress, classify_first_outbound_payload,
};

use ripdpi_proxy_runtime_adapter::model::config::{
    DesyncGroup, RelayGroupSettings, RotationPolicy, RuntimeTimeoutSettings,
};
use ripdpi_proxy_runtime_adapter::model::decision::{
    ConnectionRoute, RetrySelectionPenalty, RouteAdvance, TransportProtocol,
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

pub(in crate::runtime) fn single_payload(payload_size: usize) -> OutboundProgress {
    OutboundProgress { round: 1, payload_size, stream_start: 0, stream_end: payload_size.saturating_sub(1) }
}
