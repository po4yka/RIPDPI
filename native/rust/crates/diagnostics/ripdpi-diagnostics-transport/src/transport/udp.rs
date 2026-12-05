use std::borrow::Cow;
use std::io;
use std::net::{Ipv4Addr, SocketAddr, UdpSocket};
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::{Duration, Instant};

use ripdpi_diagnostics_contracts::util::{IO_TIMEOUT, active_scan_io_deadline};

use super::abort::ABORT_POLL_INTERVAL;
use super::types::{TransportError, UdpRelayResult};

#[path = "udp/quic_version_matrix.rs"]
pub(super) mod quic_version_matrix;

pub(super) struct UdpDatagrams<'a> {
    pub(super) initial: Cow<'a, [u8]>,
    pub(super) repeat: Cow<'a, [u8]>,
}

impl<'a> UdpDatagrams<'a> {
    pub(super) fn fixed(payload: &'a [u8]) -> Self {
        Self { initial: payload.into(), repeat: payload.into() }
    }
}

pub(super) struct UdpProbe<'a> {
    pub(super) cancel: Option<&'a AtomicBool>,
    pub(super) prepare: &'a mut dyn FnMut() -> Option<UdpDatagrams<'a>>,
    pub(super) matcher: &'a dyn Fn(&[u8], &[u8]) -> bool,
}

impl<'a> UdpProbe<'a> {
    pub(super) fn datagrams(&mut self) -> Result<UdpDatagrams<'a>, TransportError> {
        check_udp_attempt(self.cancel)?;
        (self.prepare)().ok_or(TransportError::InvalidProbePayload)
    }
}

pub(super) type ProbeExchange<'a> = (UdpRelayResult, Cow<'a, [u8]>);

pub fn relay_udp_direct(server: SocketAddr, payload: &[u8]) -> Result<(Vec<u8>, SocketAddr), TransportError> {
    relay_udp_direct_exchange(server, payload, None, &|_| true, None)
}

pub(super) fn relay_udp_direct_exchange(
    server: SocketAddr,
    payload: &[u8],
    retry: Option<&[u8]>,
    accept_response: &dyn Fn(&[u8]) -> bool,
    cancel: Option<&AtomicBool>,
) -> Result<(Vec<u8>, SocketAddr), TransportError> {
    let started = Instant::now();
    let deadline = udp_exchange_deadline(cancel)?;
    let bind_addr: SocketAddr =
        if server.is_ipv4() { (Ipv4Addr::UNSPECIFIED, 0).into() } else { (std::net::Ipv6Addr::UNSPECIFIED, 0).into() };
    let socket = super::protect::protected_udp_bind(bind_addr, server)?;
    socket.connect(server)?;
    let retry_at = if retry.is_some() { started + deadline.saturating_duration_since(started) / 2 } else { deadline };
    send_udp_before(&socket, payload, deadline, cancel)?;
    let mut saw_unmatched = false;
    let first = recv_udp_matching(&socket, retry_at, accept_response, cancel, &mut saw_unmatched);
    let result = match (first, retry) {
        (Err(TransportError::UdpRecvTimeout), Some(retry)) => send_udp_before(&socket, retry, deadline, cancel)
            .map_err(as_udp_receive_error)
            .and_then(|()| recv_udp_matching(&socket, deadline, accept_response, cancel, &mut saw_unmatched)),
        (other, _) => other,
    };
    let bytes = matched_udp_result(result, saw_unmatched)?;
    udp_remaining(deadline, cancel)?;
    Ok((bytes, socket.local_addr()?))
}

pub(super) fn cancellation_reason(cancel: Option<&AtomicBool>) -> Option<&'static str> {
    cancel.is_some_and(|flag| flag.load(Ordering::Acquire)).then_some("cancelled")
}

pub(super) fn check_udp_attempt(cancel: Option<&AtomicBool>) -> Result<(), TransportError> {
    if let Some(reason) = cancellation_reason(cancel) {
        return Err(TransportError::ProbeAborted(reason));
    }
    if active_scan_io_deadline().is_some_and(|end| Instant::now() >= end) {
        return Err(TransportError::ScanDeadlineExceeded);
    }
    Ok(())
}

pub(super) fn udp_exchange_deadline(cancel: Option<&AtomicBool>) -> Result<Instant, TransportError> {
    check_udp_attempt(cancel)?;
    let limit = Instant::now() + IO_TIMEOUT;
    Ok(active_scan_io_deadline().map_or(limit, |scan| scan.min(limit)))
}

pub(super) fn udp_remaining(deadline: Instant, cancel: Option<&AtomicBool>) -> Result<Duration, TransportError> {
    check_udp_attempt(cancel)?;
    deadline.checked_duration_since(Instant::now()).filter(|wait| !wait.is_zero()).ok_or(TransportError::UdpRecvTimeout)
}

pub(super) fn send_udp_before(
    socket: &UdpSocket,
    payload: &[u8],
    deadline: Instant,
    cancel: Option<&AtomicBool>,
) -> Result<(), TransportError> {
    let remaining = || {
        udp_remaining(deadline, cancel).map_err(|error| match error {
            TransportError::UdpRecvTimeout => {
                TransportError::Io(io::Error::new(io::ErrorKind::TimedOut, "UDP send deadline exceeded"))
            }
            other => other,
        })
    };
    socket.set_write_timeout(Some(poll_wait(remaining()?, cancel.is_some())))?;
    remaining()?;
    socket.send(payload)?;
    Ok(())
}

pub(super) fn as_udp_receive_error(error: TransportError) -> TransportError {
    match error {
        TransportError::Io(error) => TransportError::udp_recv_error(error),
        other => other,
    }
}

pub(super) fn remember_udp_failure(previous: &mut TransportError, failure: TransportError) {
    fn evidence(error: &TransportError) -> u8 {
        match error {
            TransportError::UdpRecvUnmatched => 3,
            TransportError::UdpRecvTimeout | TransportError::UdpRecvWouldBlock => 2,
            TransportError::UdpRecvFailed { .. } => 1,
            _ => 0,
        }
    }
    if evidence(&failure) >= evidence(previous) {
        *previous = failure;
    }
}

pub(super) fn poll_wait(remaining: Duration, poll: bool) -> Duration {
    let wait = if poll { remaining.min(ABORT_POLL_INTERVAL) } else { remaining };
    wait.max(Duration::from_millis(1))
}

pub(super) fn matched_udp_result<T>(
    result: Result<T, TransportError>,
    saw_unmatched: bool,
) -> Result<T, TransportError> {
    match result {
        Err(TransportError::UdpRecvTimeout | TransportError::UdpRecvWouldBlock) if saw_unmatched => {
            Err(TransportError::UdpRecvUnmatched)
        }
        result => result,
    }
}

pub(super) fn recv_udp_matching(
    socket: &UdpSocket,
    deadline: Instant,
    accept_response: &dyn Fn(&[u8]) -> bool,
    cancel: Option<&AtomicBool>,
    saw_unmatched: &mut bool,
) -> Result<Vec<u8>, TransportError> {
    let mut bytes = [0; u16::MAX as usize];
    loop {
        let remaining = udp_remaining(deadline, cancel)?;
        socket.set_read_timeout(Some(poll_wait(remaining, cancel.is_some())))?;
        match socket.recv(&mut bytes) {
            Ok(size) => {
                udp_remaining(deadline, cancel)?;
                if accept_response(&bytes[..size]) {
                    return Ok(bytes[..size].to_vec());
                }
                *saw_unmatched = true;
            }
            Err(error)
                if matches!(
                    error.kind(),
                    io::ErrorKind::Interrupted | io::ErrorKind::WouldBlock | io::ErrorKind::TimedOut
                ) => {}
            Err(error) => return Err(TransportError::udp_recv_error(error)),
        }
    }
}
