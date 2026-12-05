use std::borrow::Cow;
use std::io;
use std::net::{Ipv4Addr, SocketAddr, UdpSocket};
use std::sync::atomic::AtomicBool;
use std::time::{Duration, Instant};

use ripdpi_diagnostics_contracts::util::{IO_TIMEOUT, active_scan_io_deadline};

use super::abort::{cancellation_reason, poll_wait};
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
        UdpExchange::check_attempt(self.cancel)?;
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
    let exchange = UdpExchange::start(cancel)?;
    let bind_addr: SocketAddr =
        if server.is_ipv4() { (Ipv4Addr::UNSPECIFIED, 0).into() } else { (std::net::Ipv6Addr::UNSPECIFIED, 0).into() };
    let socket = super::protect::protected_udp_bind(bind_addr, server)?;
    socket.connect(server)?;
    let retry_at = if retry.is_some() {
        started + exchange.deadline.saturating_duration_since(started) / 2
    } else {
        exchange.deadline
    };
    exchange.send(&socket, payload)?;
    let mut saw_unmatched = false;
    let first = exchange.until(retry_at).recv_matching(&socket, accept_response, &mut saw_unmatched);
    let result = match (first, retry) {
        (Err(TransportError::UdpRecvTimeout), Some(retry)) => exchange
            .send(&socket, retry)
            .map_err(as_udp_receive_error)
            .and_then(|()| exchange.recv_matching(&socket, accept_response, &mut saw_unmatched)),
        (other, _) => other,
    };
    let bytes = UdpExchange::matched(result, saw_unmatched)?;
    exchange.remaining()?;
    Ok((bytes, socket.local_addr()?))
}

#[derive(Clone, Copy)]
pub(super) struct UdpExchange<'a> {
    deadline: Instant,
    cancel: Option<&'a AtomicBool>,
}

impl<'a> UdpExchange<'a> {
    pub(super) fn check_attempt(cancel: Option<&AtomicBool>) -> Result<(), TransportError> {
        if let Some(reason) = cancellation_reason(cancel) {
            return Err(TransportError::ProbeAborted(reason));
        }
        if active_scan_io_deadline().is_some_and(|end| Instant::now() >= end) {
            return Err(TransportError::ScanDeadlineExceeded);
        }
        Ok(())
    }

    pub(super) fn start(cancel: Option<&'a AtomicBool>) -> Result<Self, TransportError> {
        Self::check_attempt(cancel)?;
        let limit = Instant::now() + IO_TIMEOUT;
        Ok(Self { deadline: active_scan_io_deadline().map_or(limit, |scan| scan.min(limit)), cancel })
    }

    fn until(self, deadline: Instant) -> Self {
        Self { deadline, ..self }
    }

    pub(super) fn deadline(&self) -> Instant {
        self.deadline
    }

    pub(super) fn cancel(&self) -> Option<&'a AtomicBool> {
        self.cancel
    }

    pub(super) fn remaining(&self) -> Result<Duration, TransportError> {
        Self::check_attempt(self.cancel)?;
        self.deadline
            .checked_duration_since(Instant::now())
            .filter(|wait| !wait.is_zero())
            .ok_or(TransportError::UdpRecvTimeout)
    }

    pub(super) fn send(&self, socket: &UdpSocket, payload: &[u8]) -> Result<(), TransportError> {
        let remaining = || {
            self.remaining().map_err(|error| match error {
                TransportError::UdpRecvTimeout => {
                    TransportError::Io(io::Error::new(io::ErrorKind::TimedOut, "UDP send deadline exceeded"))
                }
                other => other,
            })
        };
        socket.set_write_timeout(Some(poll_wait(remaining()?, self.cancel.is_some())))?;
        remaining()?;
        socket.send(payload)?;
        Ok(())
    }

    pub(super) fn matched<T>(result: Result<T, TransportError>, saw_unmatched: bool) -> Result<T, TransportError> {
        match result {
            Err(TransportError::UdpRecvTimeout | TransportError::UdpRecvWouldBlock) if saw_unmatched => {
                Err(TransportError::UdpRecvUnmatched)
            }
            result => result,
        }
    }

    pub(super) fn recv_matching(
        &self,
        socket: &UdpSocket,
        accept_response: &dyn Fn(&[u8]) -> bool,
        saw_unmatched: &mut bool,
    ) -> Result<Vec<u8>, TransportError> {
        let mut bytes = [0; u16::MAX as usize];
        loop {
            let remaining = self.remaining()?;
            socket.set_read_timeout(Some(poll_wait(remaining, self.cancel.is_some())))?;
            match socket.recv(&mut bytes) {
                Ok(size) => {
                    self.remaining()?;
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
}

fn as_udp_receive_error(error: TransportError) -> TransportError {
    match error {
        TransportError::Io(error) => TransportError::udp_recv_error(error),
        other => other,
    }
}
