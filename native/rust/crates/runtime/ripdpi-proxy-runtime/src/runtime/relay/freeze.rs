use std::time::{Duration, Instant};

use ripdpi_proxy_runtime_adapter::platform::tcp::TcpAckProgress;
use ripdpi_proxy_runtime_adapter::protocol_payload::TlsRecordCursor;

use crate::runtime::state::model::failure::{RuntimeFreezeStallPoint, RuntimeStallDirection};

pub(in crate::runtime::relay) struct FreezeDetector {
    pub(super) window_ms: u64,
    pub(super) min_bytes: u64,
    pub(super) max_stalls: u32,
    pub(super) window_start: Instant,
    pub(super) window_bytes: u64,
    pub(super) consecutive_stalls: u32,
    upload_stalls: u32,
    acked_at_window_start: Option<u64>,
    bytes_total: u64,
    record: TlsRecordCursor,
}

impl FreezeDetector {
    pub(in crate::runtime::relay) fn new(window_ms: u32, min_bytes: u32, max_stalls: u32) -> Self {
        Self {
            window_ms: u64::from(window_ms),
            min_bytes: u64::from(min_bytes),
            max_stalls,
            window_start: Instant::now(),
            window_bytes: 0,
            consecutive_stalls: 0,
            upload_stalls: 0,
            acked_at_window_start: None,
            bytes_total: 0,
            record: TlsRecordCursor::default(),
        }
    }

    pub(super) fn is_enabled(&self) -> bool {
        self.max_stalls > 0
    }

    /// The read timeout that lets `check` run once per window even when no byte arrives.
    pub(super) fn window(&self) -> Option<Duration> {
        (self.is_enabled() && self.window_ms > 0).then(|| Duration::from_millis(self.window_ms))
    }

    pub(in crate::runtime::relay) fn record_bytes(&mut self, chunk: &[u8]) {
        self.window_bytes += chunk.len() as u64;
        self.bytes_total += chunk.len() as u64;
        self.record.observe(chunk);
    }

    pub(super) fn download_expected(&self) -> bool {
        self.record.expects_more()
    }

    pub(super) fn check(
        &mut self,
        now: Instant,
        upload: impl FnOnce() -> Option<TcpAckProgress>,
    ) -> Option<RuntimeFreezeStallPoint> {
        if !self.is_enabled() {
            return None;
        }
        if now.duration_since(self.window_start).as_millis() as u64 >= self.window_ms {
            let upload = upload();
            let download_stalled = self.window_bytes < self.min_bytes && self.download_expected();
            self.consecutive_stalls = if download_stalled { self.consecutive_stalls + 1 } else { 0 };
            let upload_stalled = upload.is_some_and(|ack| {
                let acked = ack.bytes_acked.saturating_sub(self.acked_at_window_start.unwrap_or(ack.bytes_acked));
                ack.unacked_segments > 0 && acked < self.min_bytes
            });
            let upload_counted = upload_stalled && self.acked_at_window_start.is_some();
            self.upload_stalls = if upload_counted { self.upload_stalls + 1 } else { 0 };
            self.acked_at_window_start = upload.map(|ack| ack.bytes_acked);
            self.window_start = now;
            self.window_bytes = 0;
        }
        if self.consecutive_stalls >= self.max_stalls {
            return Some(RuntimeFreezeStallPoint {
                direction: RuntimeStallDirection::Download,
                bytes: self.bytes_total,
                tls_records: self.record.tls_records(),
                post_handshake: self.record.tls_records().is_some_and(|records| records > 0),
            });
        }
        (self.upload_stalls >= self.max_stalls).then(|| RuntimeFreezeStallPoint {
            direction: RuntimeStallDirection::Upload,
            bytes: self.acked_at_window_start.unwrap_or_default(),
            tls_records: None,
            post_handshake: self.record.tls_records().is_some_and(|records| records > 0),
        })
    }
}
