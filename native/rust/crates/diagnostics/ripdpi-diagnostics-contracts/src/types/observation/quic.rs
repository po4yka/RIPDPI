use serde::{Deserialize, Serialize};

use crate::types::scan::{TransportFailureKind, transport_failure_none};

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum QuicProbeStatus {
    InitialResponse,
    InitialAck,
    InitialOther,
    InitialClose,
    Retry,
    VersionNegotiation,
    Timeout,
    InvalidResponse,
    SetupError,
    Cancelled,
    DeadlineExceeded,
    Response,
    Empty,
    Error,
    NotRun,
    Unknown,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct QuicObservationFact {
    pub host: String,
    pub status: QuicProbeStatus,
    #[serde(default = "transport_failure_none")]
    pub transport_failure: TransportFailureKind,
}

pub(super) fn quic_probe_status_not_run() -> QuicProbeStatus {
    QuicProbeStatus::NotRun
}
