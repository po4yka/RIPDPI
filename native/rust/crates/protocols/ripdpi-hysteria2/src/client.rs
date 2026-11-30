use std::collections::HashMap;
use std::sync::Arc;
use std::sync::atomic::AtomicU32;

use tokio::sync::{Mutex, mpsc};
use tokio::task::JoinHandle;

use crate::hopping_socket::{HoppingSocket, StopHoppingOnDrop};
use crate::migration::QuicMigration;
use crate::tls_quic::H3ConnectionGuard;

/// Aborts the contained task when the last owner is dropped.
///
/// Wrapped in `Arc` so `HysteriaClient` (which is `Clone`) shares ownership; the
/// task is aborted exactly once when the last clone drops.
pub(crate) struct AbortOnDrop(pub(crate) JoinHandle<()>);

impl Drop for AbortOnDrop {
    fn drop(&mut self) {
        // NEVER panic in Drop.
        self.0.abort();
    }
}

pub(crate) struct ClientInner {
    // Drop the schedule and carrier sockets before the rest of client state.
    pub(crate) _hopping_stop: StopHoppingOnDrop,
    pub(crate) endpoint: quinn::Endpoint,
    pub(crate) connection: quinn::Connection,
    pub(crate) _h3_guard: H3ConnectionGuard,
    pub(crate) next_session_id: AtomicU32,
    pub(crate) registrations: Mutex<HashMap<u32, mpsc::Sender<UdpPacket>>>,
    pub(crate) udp_supported: bool,
    pub(crate) max_datagram_size: Option<usize>,
    pub(crate) udp_ready_at: tokio::time::Instant,
    pub(crate) migration: Arc<QuicMigration>,
    pub(crate) hopping_socket: Option<Arc<HoppingSocket>>,
}

impl Drop for ClientInner {
    fn drop(&mut self) {
        // Close QUIC before releasing its carrier. Fields then drop normally;
        // no detached task or endpoint driver can keep the hopping timer alive.
        if self.hopping_socket.is_some() {
            self.connection.close(0u32.into(), b"client closed");
            self.endpoint.close(0u32.into(), b"client closed");
        }
    }
}

#[derive(Debug)]
pub(crate) struct UdpPacket {
    pub(crate) address: String,
    pub(crate) payload: Vec<u8>,
}
