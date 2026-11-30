use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum TlsProbeStatus {
    Ok,
    HandshakeFailed,
    VersionSplit,
    CertInvalid,
    Interrupted,
    NotRun,
}

pub(super) fn tls_probe_status_not_run() -> TlsProbeStatus {
    TlsProbeStatus::NotRun
}
