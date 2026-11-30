use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum TelegramVerdict {
    Ok,
    Slow,
    Partial,
    Blocked,
    Error,
    Cancelled,
    DeadlineExceeded,
    Unknown,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum TelegramTransferStatus {
    Ok,
    Slow,
    Stalled,
    Blocked,
    Error,
    Cancelled,
    DeadlineExceeded,
    Unknown,
    NotRun,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum TelegramWsTunnelStatus {
    Ok,
    Unreachable,
    Unknown,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum TelegramProbeStopReason {
    Cancelled,
    DeadlineExceeded,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum TelegramWsProbeOutcome {
    Cancelled,
    DeadlineExceeded,
    NotRun,
    OpenTimedOut,
    SubprotocolNotNegotiated,
    UpgradeRejected,
    UpgradeFailed,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct TelegramObservationFact {
    pub verdict: TelegramVerdict,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub stop_reason: Option<TelegramProbeStopReason>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub quality_score: Option<i32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub quality_score_basis: Option<String>,
    #[serde(default = "telegram_transfer_status_unknown")]
    pub download_status: TelegramTransferStatus,
    #[serde(default = "telegram_transfer_status_unknown")]
    pub upload_status: TelegramTransferStatus,
    #[serde(default)]
    pub dc_reachable: usize,
    #[serde(default)]
    pub dc_total: usize,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub dc_planned: Option<usize>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub download_avg_bps: Option<u64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub download_peak_bps: Option<u64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub upload_avg_bps: Option<u64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub upload_peak_bps: Option<u64>,
    #[serde(default)]
    pub dc_results: Vec<String>,
    #[serde(default = "telegram_ws_tunnel_status_unknown")]
    pub ws_tunnel_status: TelegramWsTunnelStatus,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub ws_tunnel_outcome: Option<TelegramWsProbeOutcome>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub ws_tunnel_open_ms: Option<u64>,
    #[serde(default)]
    pub ws_tunnel_error: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub ws_tunnel_http_status: Option<u16>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub ws_tunnel_endpoint: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub ws_tunnel_path: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub ws_tunnel_peer: Option<String>,
}

fn telegram_transfer_status_unknown() -> TelegramTransferStatus {
    TelegramTransferStatus::Unknown
}

fn telegram_ws_tunnel_status_unknown() -> TelegramWsTunnelStatus {
    TelegramWsTunnelStatus::Unknown
}
