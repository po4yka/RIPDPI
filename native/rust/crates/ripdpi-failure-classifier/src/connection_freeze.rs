use crate::{ClassifiedFailure, FailureAction, FailureClass, FailureStage};

/// The relay direction that stopped making progress.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum StallDirection {
    /// Server to client.
    Download,
    /// Client to server.
    Upload,
}

impl StallDirection {
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Download => "download",
            Self::Upload => "upload",
        }
    }
}

/// Where a relay froze: the stalled direction, the application bytes that moved in it, and, for a
/// TLS stream, the complete TLS records that moved in it.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct FreezeStallPoint {
    pub direction: StallDirection,
    pub bytes: u64,
    /// `None` when the stalled direction does not carry TLS records.
    pub tls_records: Option<u64>,
    /// The server had already completed TLS records, so the stall came after the handshake.
    pub post_handshake: bool,
}

/// Classifies a relay that went silent (no data, no RST, no FIN) while data was expected.
///
/// A stall after the TLS handshake reports `FailureStage::PostHandshake`; any other stall reports
/// `FailureStage::Relay`.
pub fn classify_connection_freeze(stall: FreezeStallPoint, stall_windows: u32, window_ms: u32) -> ClassifiedFailure {
    let stage = if stall.post_handshake { FailureStage::PostHandshake } else { FailureStage::Relay };
    let direction = stall.direction.as_str();
    let bytes = stall.bytes;
    let failure = ClassifiedFailure::new(
        FailureClass::ConnectionFreeze,
        stage,
        FailureAction::RetryWithMatchingGroup,
        format!("Connection froze: {direction} stalled after {bytes} bytes over {stall_windows} stalled windows ({window_ms}ms each)"),
    )
    .with_tag("stallDirection", direction)
    .with_tag("stallEndMode", "silence")
    .with_tag("bytesAtStall", bytes.to_string())
    .with_tag("stallWindows", stall_windows.to_string());
    match stall.tls_records {
        Some(records) => failure.with_tag("tlsRecordsAtStall", records.to_string()),
        None => failure,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_tls_download_stall_after_one_record_is_a_post_handshake_freeze_with_its_stall_point() {
        let f = classify_connection_freeze(
            FreezeStallPoint {
                direction: StallDirection::Download,
                bytes: 16_413,
                tls_records: Some(1),
                post_handshake: true,
            },
            3,
            5000,
        );
        assert_eq!(f.class, FailureClass::ConnectionFreeze);
        assert_eq!(f.stage, FailureStage::PostHandshake);
        assert_eq!(f.action, FailureAction::RetryWithMatchingGroup);
        assert!(f.evidence.summary.contains("download stalled after 16413 bytes"));
        for tag in [
            "stallDirection=download",
            "stallEndMode=silence",
            "bytesAtStall=16413",
            "tlsRecordsAtStall=1",
            "stallWindows=3",
        ] {
            assert!(f.evidence.tags.iter().any(|t| t == tag), "missing {tag} in {:?}", f.evidence.tags);
        }
    }

    #[test]
    fn a_stall_before_any_server_record_stays_a_relay_freeze_without_a_record_count() {
        let plain = classify_connection_freeze(
            FreezeStallPoint {
                direction: StallDirection::Upload,
                bytes: 900,
                tls_records: None,
                post_handshake: false,
            },
            3,
            5000,
        );
        assert_eq!(plain.stage, FailureStage::Relay);
        assert!(plain.evidence.tags.iter().any(|t| t == "stallDirection=upload"));
        assert!(!plain.evidence.tags.iter().any(|t| t.starts_with("tlsRecordsAtStall")));

        let upload_after_handshake = classify_connection_freeze(
            FreezeStallPoint {
                direction: StallDirection::Upload,
                bytes: 16_000,
                tls_records: None,
                post_handshake: true,
            },
            1,
            1000,
        );
        assert_eq!(upload_after_handshake.stage, FailureStage::PostHandshake);
    }
}
