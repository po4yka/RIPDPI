use smoltcp::iface::{SocketHandle, SocketSet};
use smoltcp::socket::tcp::{Socket as TcpSocket, State};
use tracing::debug;

use crate::ActiveSessions;

pub(super) fn remove_evicted_session_socket(
    socket_set: &mut SocketSet<'static>,
    sessions: &mut ActiveSessions,
    evicted_handle: Option<SocketHandle>,
) {
    if let Some(evicted_handle) = evicted_handle {
        if socket_set.get::<TcpSocket>(evicted_handle).state() == State::TimeWait {
            socket_set.remove(evicted_handle);
        } else {
            sessions.retire_socket(socket_set, evicted_handle);
        }
        debug!("Evicted session socket {:?} retired", evicted_handle);
    }
}
