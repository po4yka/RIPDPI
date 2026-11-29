use std::time::{Duration, Instant};

use ripdpi_proxy_runtime_adapter::platform::tcp::TcpAckProgress;

use super::super::super::failure::{RuntimeFreezeStallPoint, RuntimeStallDirection};

/// Largest TLS plaintext fragment (RFC 8446 section 5.1). A record at least this long was cut
/// from a longer stream, so the sender almost always has more data right behind it.
const FULL_TLS_RECORD_LEN: usize = 1 << 14;

/// Detects a relay that stops making progress while data is still expected.
///
/// A window is stalled when fewer than `min_bytes` move in a direction that has data in flight:
/// - download: the stream rests inside a TLS record, or right after a full-size record;
/// - upload: the upstream socket has unacknowledged segments and the peer acknowledges nothing new.
///
/// An idle keepalive, a long poll, or a peer that closes its receive window rests at a small
/// record boundary with nothing unacknowledged, so it never counts as stalled.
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
    record: TlsRecordProgress,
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
            record: TlsRecordProgress::default(),
        }
    }

    pub(super) fn is_enabled(&self) -> bool {
        self.max_stalls > 0
    }

    /// The read timeout that lets `check` run once per window even when no byte arrives.
    pub(super) fn window(&self) -> Option<Duration> {
        (self.is_enabled() && self.window_ms > 0).then(|| Duration::from_millis(self.window_ms))
    }

    /// Records inbound bytes forwarded to the client, including the first response.
    pub(in crate::runtime::relay) fn record_bytes(&mut self, chunk: &[u8]) {
        self.window_bytes += chunk.len() as u64;
        self.bytes_total += chunk.len() as u64;
        self.record.observe(chunk);
    }

    /// True while the inbound stream has data in flight: it rests inside a TLS record or right
    /// after a full-size one.
    pub(super) fn download_expected(&self) -> bool {
        self.record.expects_more()
    }

    /// Closes the current window once it has elapsed and returns the stall point once either
    /// direction has stalled for `max_stalls` consecutive windows. `upload` reads the upstream
    /// socket's acknowledgement state, `None` where the platform cannot; it runs once per window.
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
            // The first sample only sets the baseline: an earlier window may have acknowledged data.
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

/// Tracks the inbound position relative to TLS record boundaries.
#[derive(Default)]
struct TlsRecordProgress {
    header: [u8; 5],
    header_len: usize,
    body_left: usize,
    last_record_len: usize,
    records: u64,
    not_tls: bool,
}

impl TlsRecordProgress {
    fn observe(&mut self, mut bytes: &[u8]) {
        while !self.not_tls && !bytes.is_empty() {
            if self.body_left > 0 {
                let take = self.body_left.min(bytes.len());
                self.body_left -= take;
                bytes = &bytes[take..];
                if self.body_left == 0 {
                    self.records += 1;
                }
                continue;
            }
            self.header[self.header_len] = bytes[0];
            self.header_len += 1;
            bytes = &bytes[1..];
            if self.header_len == self.header.len() {
                self.header_len = 0;
                // Record types 20..=23 (RFC 8446 section 5.1) with a 0x03 major version.
                self.not_tls = !(0x14..=0x17).contains(&self.header[0]) || self.header[1] != 0x03;
                self.body_left = usize::from(u16::from_be_bytes([self.header[3], self.header[4]]));
                self.last_record_len = self.body_left;
                if self.body_left == 0 && !self.not_tls {
                    self.records += 1;
                }
            }
        }
    }

    fn expects_more(&self) -> bool {
        !self.not_tls && (self.header_len > 0 || self.body_left > 0 || self.last_record_len >= FULL_TLS_RECORD_LEN)
    }

    /// Complete TLS records seen, or `None` once the stream proved not to be TLS.
    fn tls_records(&self) -> Option<u64> {
        (!self.not_tls).then_some(self.records)
    }
}
