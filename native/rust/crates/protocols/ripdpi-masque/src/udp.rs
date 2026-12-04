use std::io;
use std::time::{Duration, Instant};

use bytes::{Buf, Bytes};
use tokio::sync::mpsc;
use tokio::task::JoinHandle;

use crate::capsule::encode_connect_udp_payload;

type H3RequestSender = h3::client::SendRequest<h3_quinn::OpenStreams, Bytes>;

/// An H2 flow whose send queue stays full this long has a stalled carrier (for
/// example a black-holed TCP connection after a handover): replace it.
pub(crate) const H2_STALL_LIMIT: Duration = Duration::from_secs(5);
const H3_DATAGRAM_TOO_LARGE: &str = "masque_h3_datagram_too_large: payload exceeds the current QUIC path limit";

fn h3_datagram_send_error(error: quinn::SendDatagramError) -> io::Error {
    match error {
        quinn::SendDatagramError::TooLarge => io::Error::new(io::ErrorKind::InvalidInput, H3_DATAGRAM_TOO_LARGE),
        other => io::Error::other(format!("failed to send MASQUE UDP datagram: {other}")),
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct MasqueQuicPathSnapshot {
    pub current_mtu: u16,
    pub max_datagram_size: Option<usize>,
    pub sent_datagram_frames: u64,
    pub received_datagram_frames: u64,
    pub lost_packets: u64,
    pub sent_plpmtud_probes: u64,
    pub lost_plpmtud_probes: u64,
    pub black_holes_detected: u64,
}

pub(crate) enum MasqueUdpSender {
    H3 { connection: quinn::Connection, stream_id: h3::quic::StreamId },
    H2(mpsc::Sender<Vec<u8>>),
}

/// Drop order: the `Drop::drop` body aborts both `driver_task` and
/// `reader_task` (tokio `.abort()` is non-blocking and merely flips
/// the task's cancellation flag) before any field drops. After the
/// body returns, the fields drop in declaration order: `sender`, the retained
/// H3 request sender that keeps the connection open, then the two `JoinHandle`s. Dropping
/// a `JoinHandle` without `await` is a detach -- the tokio runtime
/// reclaims the task on its next scheduler tick. Because both
/// aborts fire BEFORE `sender` drops, the tasks observe
/// cancellation rather than a `BrokenPipe` on their next `.await`.
pub(crate) struct MasqueUdpFlow {
    pub(crate) sender: MasqueUdpSender,
    _request_sender: Option<H3RequestSender>,
    pub(crate) driver_task: JoinHandle<()>,
    pub(crate) reader_task: JoinHandle<()>,
    path_connection: Option<quinn::Connection>,
    datagram_stream_id_len: usize,
    last_used: Instant,
    /// When the H2 send queue became full, until a datagram is queued again.
    pub(crate) h2_full_since: Option<Instant>,
    pub(crate) dropped_datagrams: u64,
}

impl MasqueUdpFlow {
    pub(crate) fn new(
        sender: MasqueUdpSender,
        request_sender: Option<H3RequestSender>,
        driver_task: JoinHandle<()>,
        reader_task: JoinHandle<()>,
        path_connection: Option<quinn::Connection>,
        datagram_stream_id_len: usize,
    ) -> Self {
        Self {
            sender,
            _request_sender: request_sender,
            driver_task,
            reader_task,
            path_connection,
            datagram_stream_id_len,
            last_used: Instant::now(),
            h2_full_since: None,
            dropped_datagrams: 0,
        }
    }

    /// The proxy closed the tunnel (finished reader) or its carrier is gone.
    pub(crate) fn is_dead(&self) -> bool {
        self.reader_task.is_finished()
            || match &self.sender {
                MasqueUdpSender::H3 { connection, .. } => connection.close_reason().is_some(),
                MasqueUdpSender::H2(sender) => {
                    sender.is_closed()
                        || (sender.capacity() == 0
                            && self.h2_full_since.is_some_and(|since| since.elapsed() >= H2_STALL_LIMIT))
                }
            }
    }

    pub(crate) fn send(&mut self, payload: &[u8]) -> io::Result<()> {
        let result =
            match &mut self.sender {
                MasqueUdpSender::H3 { connection, stream_id } => {
                    let datagram = encode_connect_udp_payload(0, payload)
                        .map_err(|error| io::Error::new(io::ErrorKind::InvalidInput, error.to_string()))?;
                    if self.path_connection.as_ref().and_then(quinn::Connection::max_datagram_size).is_some_and(
                        |max_datagram_size| datagram.len() + self.datagram_stream_id_len > max_datagram_size,
                    ) {
                        return Err(io::Error::new(io::ErrorKind::InvalidInput, H3_DATAGRAM_TOO_LARGE));
                    }
                    let mut encoded = h3_datagram::datagram::Datagram::new(*stream_id, Bytes::from(datagram)).encode();
                    let encoded_len = encoded.remaining();
                    connection.send_datagram(encoded.copy_to_bytes(encoded_len)).map_err(h3_datagram_send_error)
                }
                MasqueUdpSender::H2(sender) => match sender.try_send(payload.to_vec()) {
                    Ok(()) => {
                        self.h2_full_since = None;
                        Ok(())
                    }
                    // UDP is lossy: a full queue (the H2 stream is flow-control blocked)
                    // drops this datagram instead of failing the association. A queue
                    // that stays full marks the flow stalled (see `is_dead`).
                    Err(mpsc::error::TrySendError::Full(_)) => {
                        self.dropped_datagrams += 1;
                        if self.h2_full_since.is_none() {
                            self.h2_full_since = Some(Instant::now());
                            tracing::debug!(
                                kind = "masque_h2_udp_queue_full",
                                dropped = self.dropped_datagrams,
                                "MASQUE H2 UDP send queue is full, dropping datagrams"
                            );
                        }
                        Ok(())
                    }
                    Err(mpsc::error::TrySendError::Closed(_)) => {
                        Err(io::Error::new(io::ErrorKind::BrokenPipe, "MASQUE H2 UDP stream closed"))
                    }
                },
            };
        if result.is_ok() {
            self.mark_used();
        }
        result
    }

    pub(crate) fn mark_used(&mut self) {
        self.last_used = Instant::now();
    }

    pub(crate) fn last_used(&self) -> Instant {
        self.last_used
    }

    #[cfg(test)]
    pub(crate) fn with_last_used(mut self, last_used: Instant) -> Self {
        self.last_used = last_used;
        self
    }

    #[cfg(test)]
    pub(crate) fn path_connection(&self) -> Option<&quinn::Connection> {
        self.path_connection.as_ref()
    }

    pub(crate) fn quic_path_snapshot(&self) -> Option<MasqueQuicPathSnapshot> {
        let connection = self.path_connection.as_ref()?;
        let stats = connection.stats();
        let path = stats.path;
        Some(MasqueQuicPathSnapshot {
            current_mtu: path.current_mtu,
            max_datagram_size: connection.max_datagram_size(),
            sent_datagram_frames: stats.frame_tx.datagram,
            received_datagram_frames: stats.frame_rx.datagram,
            lost_packets: path.lost_packets,
            sent_plpmtud_probes: path.sent_plpmtud_probes,
            lost_plpmtud_probes: path.lost_plpmtud_probes,
            black_holes_detected: path.black_holes_detected,
        })
    }
}

impl Drop for MasqueUdpFlow {
    fn drop(&mut self) {
        self.driver_task.abort();
        self.reader_task.abort();
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    #[test]
    fn quic_too_large_race_maps_to_stable_invalid_input_contract() {
        let error = h3_datagram_send_error(quinn::SendDatagramError::TooLarge);

        assert_eq!(error.kind(), io::ErrorKind::InvalidInput);
        assert!(error.to_string().contains("masque_h3_datagram_too_large"));
    }

    pub(crate) fn test_flow(last_used: Instant) -> MasqueUdpFlow {
        let (sender, _receiver) = mpsc::channel(1);
        let driver_task = tokio::spawn(std::future::pending());
        let reader_task = tokio::spawn(std::future::pending());
        MasqueUdpFlow::new(MasqueUdpSender::H2(sender), None, driver_task, reader_task, None, 0)
            .with_last_used(last_used)
    }

    #[tokio::test]
    async fn h2_send_drops_a_datagram_when_the_queue_is_full_and_fails_once_closed() {
        let (sender, receiver) = mpsc::channel(1);
        let driver_task = tokio::spawn(std::future::pending());
        let reader_task = tokio::spawn(std::future::pending());
        let mut flow = MasqueUdpFlow::new(MasqueUdpSender::H2(sender), None, driver_task, reader_task, None, 0);

        flow.send(b"queued").expect("first datagram is queued");
        flow.send(b"dropped").expect("a full queue drops the datagram");
        drop(receiver);

        assert_eq!(flow.send(b"closed").expect_err("closed stream").kind(), io::ErrorKind::BrokenPipe);
    }

    #[tokio::test]
    async fn an_h2_flow_is_stalled_only_while_its_queue_stays_full() {
        let (sender, mut receiver) = mpsc::channel(1);
        let driver_task = tokio::spawn(std::future::pending());
        let reader_task = tokio::spawn(std::future::pending());
        let mut flow = MasqueUdpFlow::new(MasqueUdpSender::H2(sender), None, driver_task, reader_task, None, 0);
        flow.send(b"queued").expect("queued");
        flow.send(b"dropped").expect("dropped");
        assert!(!flow.is_dead(), "a full queue is not a stall yet");

        flow.h2_full_since = flow.h2_full_since.map(|since| since - H2_STALL_LIMIT);
        assert!(flow.is_dead(), "a queue full for the stall limit marks the carrier stalled");
        assert_eq!(flow.dropped_datagrams, 1);

        receiver.recv().await.expect("the writer drains one datagram");
        assert!(!flow.is_dead(), "a draining writer is not stalled");
        flow.send(b"queued again").expect("queued");
        assert_eq!(flow.h2_full_since, None);
    }
}
