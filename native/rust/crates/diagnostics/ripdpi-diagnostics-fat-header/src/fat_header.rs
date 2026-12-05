mod classification;
mod probe_execution;
mod request_io;
mod status_types;
#[cfg(test)]
mod tests;
mod timing;
mod tls_setup;
mod volume;

pub use classification::{classify_tcp_block_method, fat_status_label};
pub use probe_execution::{run_fat_header_attempt, run_fat_header_attempt_with_key_log, run_ordinary_exchange};
pub use status_types::{FatHeaderObservation, FatHeaderStatus, StallEndMode};
pub use volume::{StallDirection, VOLUME_LEG_BYTES, VolumeLegObservation, VolumeStatus, run_volume_leg};

use ripdpi_diagnostics_contracts::util::FAT_HEADER_THRESHOLD_BYTES;

pub fn fat_threshold_reached(bytes_sent: usize) -> bool {
    bytes_sent >= FAT_HEADER_THRESHOLD_BYTES.saturating_sub(2 * 1024)
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum StallControl {
    NotRun,
    AfterSucceeded,
    AfterFailed,
}

pub fn silent_after_threshold(observation: &FatHeaderObservation) -> bool {
    observation.stall_end_mode == Some(StallEndMode::Silence) && fat_threshold_reached(observation.bytes_sent)
}

pub fn stall_confirmed(observation: &FatHeaderObservation, control: StallControl) -> bool {
    silent_after_threshold(observation) && observation.responses_seen >= 1 && control == StallControl::AfterSucceeded
}

pub fn classify_fat_header_outcome(observation: &FatHeaderObservation, control: StallControl) -> &'static str {
    match observation.status {
        FatHeaderStatus::Timeout if stall_confirmed(observation, control) => "tcp_16kb_blocked",
        FatHeaderStatus::Timeout if silent_after_threshold(observation) => "tcp_freeze_after_threshold",
        FatHeaderStatus::Success => "tcp_fat_header_ok",
        FatHeaderStatus::Inconclusive => "inconclusive",
        FatHeaderStatus::Reset => "tcp_reset",
        FatHeaderStatus::Timeout => "tcp_timeout",
        FatHeaderStatus::ConnectFailed => "tcp_connect_failed",
        FatHeaderStatus::HandshakeFailed => "tls_handshake_failed",
    }
}

pub fn tcp_attention_confidence(observation: &FatHeaderObservation, control: StallControl) -> &'static str {
    if stall_confirmed(observation, control) {
        "confirmed"
    } else if silent_after_threshold(observation) {
        "unconfirmed"
    } else {
        match observation.status {
            FatHeaderStatus::Reset | FatHeaderStatus::Timeout | FatHeaderStatus::HandshakeFailed => "low",
            _ => "none",
        }
    }
}
