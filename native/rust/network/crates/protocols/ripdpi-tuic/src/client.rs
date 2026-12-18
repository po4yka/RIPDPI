use std::collections::HashMap;
use std::sync::Arc;
use std::sync::atomic::{AtomicU16, AtomicUsize, Ordering};
use std::time::Duration;

use tokio::sync::Mutex;
use tokio::task::JoinHandle;

use crate::migration::QuicMigration;
use crate::protocol::{HEARTBEAT_DATAGRAM, UdpPacket};

/// Aborts the contained task when the last owner is dropped.
///
/// Wrapped in `Arc` so `TuicClient` (which is `Clone`) shares ownership; the
/// task is aborted exactly once when the last clone drops.
pub(crate) struct AbortOnDrop(pub(crate) JoinHandle<()>);

impl Drop for AbortOnDrop {
    fn drop(&mut self) {
        // NEVER panic in Drop.
        self.0.abort();
    }
}

/// TUIC v5 Heartbeat period while relay tasks are active. The reference
/// client sends one every 3 s; tuic-server closes a connection after 10 s of
/// silence by default.
const HEARTBEAT_INTERVAL: Duration = if cfg!(test) { Duration::from_millis(200) } else { Duration::from_secs(3) };

pub(crate) struct ClientInner {
    pub(crate) connection: quinn::Connection,
    pub(crate) udp_enabled: bool,
    pub(crate) next_assoc_id: AtomicU16,
    pub(crate) registrations: Mutex<HashMap<u16, tokio::sync::mpsc::Sender<UdpPacket>>>,
    pub(crate) max_datagram_size: Option<usize>,
    pub(crate) migration: Arc<QuicMigration>,
    /// Open TCP relays and UDP sessions; heartbeats run only while non-zero.
    pub(crate) active_tasks: AtomicUsize,
    /// Aborts the datagram dispatcher when the last client or session drops.
    /// Empty when UDP is disabled or the connection has no datagrams.
    pub(crate) dispatch_task: std::sync::OnceLock<AbortOnDrop>,
}

/// Counts one relay task (a TCP stream or a UDP session) for the heartbeat.
pub(crate) struct ActiveTask(Arc<ClientInner>);

impl ActiveTask {
    pub(crate) fn new(inner: Arc<ClientInner>) -> Self {
        // Ordering: Relaxed — a standalone counter read only as a heartbeat
        // on/off hint; no other memory is published through it.
        inner.active_tasks.fetch_add(1, Ordering::Relaxed);
        Self(inner)
    }
}

impl Drop for ActiveTask {
    fn drop(&mut self) {
        // Ordering: Relaxed — see `ActiveTask::new`.
        self.0.active_tasks.fetch_sub(1, Ordering::Relaxed);
    }
}

/// Sends a TUIC Heartbeat datagram every [`HEARTBEAT_INTERVAL`] while a relay
/// task is active, so the server's idle timeout and NAT bindings do not
/// close an established but quiet flow. An idle carrier stays silent.
///
/// # Cancel safety
///
/// Cancel-safe: it holds only a weak connection handle and returns once the
/// client, its streams and its UDP sessions are all gone.
pub(crate) async fn send_heartbeats(inner: std::sync::Weak<ClientInner>) {
    let mut ticker = tokio::time::interval_at(tokio::time::Instant::now() + HEARTBEAT_INTERVAL, HEARTBEAT_INTERVAL);
    ticker.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
    loop {
        ticker.tick().await;
        let Some(inner) = inner.upgrade() else {
            return;
        };
        // Ordering: Relaxed — see `ActiveTask::new`.
        if inner.active_tasks.load(Ordering::Relaxed) == 0 {
            continue;
        }
        // Every send error (closed connection, datagrams disabled) is terminal.
        if inner.connection.send_datagram(bytes::Bytes::from_static(&HEARTBEAT_DATAGRAM)).is_err() {
            return;
        }
    }
}
