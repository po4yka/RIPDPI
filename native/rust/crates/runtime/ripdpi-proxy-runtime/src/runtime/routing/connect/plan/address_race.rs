use std::io;
use std::net::SocketAddr;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc;
use std::thread;
use std::time::{Duration, Instant};

use super::ConnectAttemptError;

const STAGGER: Duration = Duration::from_millis(250);
const MAX_IN_FLIGHT: usize = 4;

pub(super) fn first_connected<T: Send>(
    targets: &[SocketAddr],
    budget: Duration,
    shutdown: &dyn Fn() -> bool,
    connect: impl Fn(SocketAddr, &dyn Fn() -> bool, Duration) -> Result<Option<T>, ConnectAttemptError> + Sync,
) -> Result<Option<(SocketAddr, T)>, ConnectAttemptError> {
    let deadline = Instant::now() + budget;
    let stopped = AtomicBool::new(false);
    let cancelled = || stopped.load(Ordering::Relaxed);
    thread::scope(|scope| {
        let (tx, rx) = mpsc::channel();
        let mut candidates = targets.iter().copied().peekable();
        let mut active = 0;
        let mut next_start = Instant::now();
        let mut last_error = None;
        let result = loop {
            let now = Instant::now();
            if shutdown() {
                break Err(io_error(io::ErrorKind::ConnectionAborted.into()));
            }
            if now >= deadline {
                break Err(io_error(io::ErrorKind::TimedOut.into()));
            }
            if active < MAX_IN_FLIGHT
                && now >= next_start
                && let Some(candidate) = candidates.next()
            {
                let waves = 1 + candidates.len() / MAX_IN_FLIGHT;
                let timeout = (deadline - now) / u32::try_from(waves).unwrap_or(u32::MAX);
                let tx = tx.clone();
                let connect = &connect;
                let cancelled = &cancelled;
                let worker =
                    thread::Builder::new().name("proxy-address-connect".into()).spawn_scoped(scope, move || {
                        let _ = tx.send((candidate, connect(candidate, cancelled, timeout)));
                    });
                if let Err(error) = worker {
                    last_error = Some(io_error(error));
                    continue;
                }
                active += 1;
                next_start = now + STAGGER.min(timeout / MAX_IN_FLIGHT as u32);
            }
            if active == 0 {
                break last_error.map_or(Ok(None), Err);
            }
            let wake =
                if active < MAX_IN_FLIGHT && candidates.peek().is_some() { next_start.min(deadline) } else { deadline };
            if let Ok((candidate, result)) = rx.recv_timeout(wake.saturating_duration_since(Instant::now())) {
                active -= 1;
                match result {
                    Ok(Some(connected)) => break Ok(Some((candidate, connected))),
                    Err(error) if error.is_local_failure(shutdown()) => break Err(error),
                    Err(error) => last_error = Some(error),
                    Ok(None) => {}
                }
                next_start = Instant::now();
            }
        };
        stopped.store(true, Ordering::Relaxed);
        result
    })
}

fn io_error(source: io::Error) -> ConnectAttemptError {
    ConnectAttemptError { source, tcp_total_retransmissions: None, tcp_fast_open_enabled: false }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::net::{Ipv4Addr, Ipv6Addr};
    use std::sync::atomic::AtomicUsize;

    #[test]
    fn a_slow_address_is_cancelled_when_the_other_family_connects() {
        let first = SocketAddr::from((Ipv4Addr::LOCALHOST, 443));
        let second = SocketAddr::from((Ipv6Addr::LOCALHOST, 443));
        let live = AtomicUsize::new(0);
        let started = Instant::now();
        let (winner, ()) =
            first_connected(&[first, second], Duration::from_secs(3), &|| false, |candidate, stop, _| {
                if candidate == second {
                    assert!(started.elapsed() >= STAGGER);
                    assert_eq!(live.load(Ordering::SeqCst), 1);
                    return Ok(Some(()));
                }
                live.fetch_add(1, Ordering::SeqCst);
                while !stop() {
                    thread::sleep(Duration::from_millis(2));
                }
                live.fetch_sub(1, Ordering::SeqCst);
                Err(io_error(io::ErrorKind::ConnectionAborted.into()))
            })
            .unwrap()
            .unwrap();
        assert_eq!(winner, second);
        assert_eq!(live.load(Ordering::SeqCst), 0);
    }

    #[test]
    fn a_refused_candidate_does_not_consume_the_stagger_budget() {
        let first = SocketAddr::from((Ipv4Addr::LOCALHOST, 12));
        let second = SocketAddr::from((Ipv4Addr::LOCALHOST, 13));
        let (winner, ()) = first_connected(&[first, second], STAGGER, &|| false, |candidate, _, _| {
            if candidate == first { Err(io_error(io::ErrorKind::ConnectionRefused.into())) } else { Ok(Some(())) }
        })
        .unwrap()
        .unwrap();
        assert_eq!(winner, second);
    }
}
