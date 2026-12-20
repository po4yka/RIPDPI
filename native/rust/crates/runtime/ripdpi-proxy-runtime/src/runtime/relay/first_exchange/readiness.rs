use ripdpi_proxy_runtime_adapter::platform::socket::{Interest, PollFd, poll};
use ripdpi_ws_transport_port::ClientStream;
use std::io;
use std::net::TcpStream;
use std::os::fd::AsRawFd;
use std::time::{Duration, Instant};

use crate::runtime::state::RuntimeState;

#[derive(PartialEq, Eq)]
pub(super) enum Readiness {
    Client,
    Upstream,
    Timeout,
}

pub(super) fn wait_for_readiness(
    state: &RuntimeState,
    client: Option<&ClientStream>,
    upstream: &TcpStream,
    deadline: Option<Instant>,
) -> io::Result<Readiness> {
    loop {
        if state.control.shutdown_requested() {
            return Err(io::Error::new(io::ErrorKind::Interrupted, "proxy stopped during first response"));
        }
        let remaining = deadline.map(|deadline| deadline.saturating_duration_since(Instant::now()));
        // This heartbeat checks owner cancellation; it does not change a response deadline.
        let timeout = remaining.unwrap_or(Duration::from_millis(100)).min(Duration::from_millis(100));
        let mut descriptors = [
            PollFd::new(upstream.as_raw_fd(), Interest::Read),
            PollFd::new(client.map_or(-1, AsRawFd::as_raw_fd), Interest::Read),
        ];
        match poll(&mut descriptors, timeout) {
            Err(error) if error.kind() == io::ErrorKind::Interrupted => continue,
            Err(error) => return Err(error),
            Ok(_) => {}
        }
        // Preserve response classification when both directions become ready.
        if descriptors[0].is_ready() {
            return Ok(Readiness::Upstream);
        }
        if descriptors[1].is_ready() {
            return Ok(Readiness::Client);
        }
        if deadline.is_some_and(|deadline| Instant::now() >= deadline) {
            return Ok(Readiness::Timeout);
        }
    }
}
