use std::io;
use std::sync::{Arc, Mutex, MutexGuard, TryLockError};
use std::time::{Duration, Instant};

use crate::endpoint::{ClientSocketSpec, build_client_udp_socket};

pub(crate) const MIGRATION_COOLDOWN: Duration =
    if cfg!(test) { Duration::from_millis(100) } else { Duration::from_secs(30) };
/// Reverted attempts after which the connection stops migrating: a server
/// that never challenges a new path does not migrate.
const MAX_MIGRATION_REVERTS: u8 = 2;
/// How long the server may take to challenge the rebound path before the
/// migration rolls back. It sends PATH_CHALLENGE within one RTT of the first
/// packet it gets from the new address (RFC 9000 section 9.3).
pub(crate) const PATH_EVIDENCE_TIMEOUT: Duration =
    if cfg!(test) { Duration::from_millis(500) } else { Duration::from_secs(3) };
const PATH_EVIDENCE_POLL: Duration = Duration::from_millis(20);

pub(crate) struct QuicMigration {
    endpoint: quinn::Endpoint,
    socket_spec: ClientSocketSpec,
    migrate_after_handshake: bool,
    state: Mutex<QuicMigrationState>,
}

struct QuicMigrationState {
    status: Option<String>,
    reason: Option<String>,
    validated: bool,
    cooldown_until: Option<Instant>,
    reverts: u8,
    current_socket: std::net::UdpSocket,
    previous_socket: Option<std::net::UdpSocket>,
}

impl QuicMigration {
    pub(crate) fn new_not_attempted(
        endpoint: quinn::Endpoint,
        current_socket: std::net::UdpSocket,
        socket_spec: ClientSocketSpec,
        migrate_after_handshake: bool,
    ) -> Self {
        Self {
            endpoint,
            socket_spec,
            migrate_after_handshake,
            state: Mutex::new(QuicMigrationState {
                status: Some("not_attempted".to_string()),
                reason: None,
                validated: false,
                cooldown_until: None,
                reverts: 0,
                current_socket,
                previous_socket: None,
            }),
        }
    }

    fn lock(&self) -> MutexGuard<'_, QuicMigrationState> {
        self.state.lock().unwrap_or_else(std::sync::PoisonError::into_inner)
    }

    pub(crate) fn snapshot(&self) -> (Option<String>, Option<String>) {
        match self.state.try_lock() {
            Ok(state) => (state.status.clone(), state.reason.clone()),
            Err(TryLockError::Poisoned(poisoned)) => {
                let state = poisoned.into_inner();
                (state.status.clone(), state.reason.clone())
            }
            Err(TryLockError::WouldBlock) => (Some("not_attempted".to_string()), None),
        }
    }
}

type CompleteAction = Box<dyn FnOnce(&str) + Send>;
type RollbackAction = Box<dyn FnOnce(&str) -> io::Result<()> + Send>;

pub(crate) struct MigrationAttempt {
    complete: Option<CompleteAction>,
    rollback: Option<RollbackAction>,
    /// PATH_CHALLENGE frames received before the rebind.
    path_challenges_before: u64,
}

impl MigrationAttempt {
    fn new<C, R>(path_challenges_before: u64, complete: C, rollback: R) -> Self
    where
        C: FnOnce(&str) + Send + 'static,
        R: FnOnce(&str) -> io::Result<()> + Send + 'static,
    {
        Self { complete: Some(Box::new(complete)), rollback: Some(Box::new(rollback)), path_challenges_before }
    }

    pub(crate) fn complete(mut self, reason: &str) {
        self.rollback = None;
        if let Some(complete) = self.complete.take() {
            complete(reason);
        }
    }

    /// Confirms the migration from a spawned task, so that no stream or
    /// datagram waits for the server: see [`Self::confirm`]. Call it after
    /// the operation that sends on the new path. Without a runtime the
    /// attempt rolls back at once.
    pub(crate) fn confirm_in_background(self, connection: &quinn::Connection, reason: &'static str) {
        let Ok(handle) = tokio::runtime::Handle::try_current() else {
            return;
        };
        let connection = connection.clone();
        handle.spawn(async move {
            if let Err(error) = self.confirm(&connection, reason).await {
                tracing::debug!(kind = ?error.kind(), "TUIC migration rollback failed");
            }
        });
    }

    /// Completes the migration with `reason` once the server challenges the
    /// new path, and rolls it back if no challenge arrives within
    /// [`PATH_EVIDENCE_TIMEOUT`]. Opening a stream or queueing a datagram is
    /// local, and does not show that the server can reach the new path.
    ///
    /// # Cancel safety
    ///
    /// cancel-safe: dropping the future drops the attempt, which rolls the
    /// migration back.
    async fn confirm(self, connection: &quinn::Connection, reason: &str) -> io::Result<()> {
        // Not any received packet: quinn keeps reading the old socket until
        // a packet arrives on the new one. The server sends PATH_CHALLENGE
        // only to an address it got packets from.
        let deadline = tokio::time::Instant::now() + PATH_EVIDENCE_TIMEOUT;
        while connection.stats().frame_rx.path_challenge == self.path_challenges_before {
            if tokio::time::Instant::now() >= deadline {
                return self.rollback("path_unconfirmed_after_rebind");
            }
            tokio::time::sleep(PATH_EVIDENCE_POLL).await;
        }
        self.complete(reason);
        Ok(())
    }

    pub(crate) fn rollback(mut self, reason: &str) -> io::Result<()> {
        self.complete = None;
        self.rollback.take().map_or(Ok(()), |rollback| rollback(reason))
    }
}

impl Drop for MigrationAttempt {
    fn drop(&mut self) {
        if let Some(rollback) = self.rollback.take() {
            let _ = rollback("operation_cancelled_after_rebind");
        }
    }
}

impl QuicMigration {
    pub(crate) fn begin_quic_migration(
        self: &Arc<Self>,
        connection: &quinn::Connection,
    ) -> io::Result<Option<MigrationAttempt>> {
        let mut state = self.lock();
        if !self.should_attempt_quic_migration(&state) {
            return Ok(None);
        }

        let old_socket = state.current_socket.try_clone()?;
        let new_socket = build_client_udp_socket(&self.socket_spec)?;
        let new_socket_clone = new_socket.try_clone()?;
        match self.endpoint.rebind(new_socket) {
            Ok(()) => {
                state.current_socket = new_socket_clone;
                state.status = Some("not_attempted".to_string());
                state.reason = Some("path_challenge_pending".to_string());
                state.previous_socket = Some(old_socket);
                drop(state);
                let (on_complete, on_rollback) = (Arc::clone(self), Arc::clone(self));
                let attempt = MigrationAttempt::new(
                    connection.stats().frame_rx.path_challenge,
                    move |reason| on_complete.complete_quic_migration(reason),
                    move |reason| {
                        let result = on_rollback.rollback_quic_migration(reason);
                        if result.is_err() {
                            on_rollback.mark_migration_failed("rollback_failed");
                        }
                        result
                    },
                );
                Ok(Some(attempt))
            }
            Err(error) => {
                state.status = Some("failed".to_string());
                state.reason = Some("endpoint_rebind_failed".to_string());
                state.cooldown_until = Some(Instant::now() + MIGRATION_COOLDOWN);
                Err(error)
            }
        }
    }

    fn complete_quic_migration(&self, reason: &str) {
        let mut state = self.lock();
        if state.previous_socket.is_some() || state.validated {
            state.status = Some("validated".to_string());
            state.reason = Some(reason.to_string());
            state.validated = true;
            state.previous_socket = None;
        }
    }

    fn rollback_quic_migration(&self, reason: &str) -> io::Result<()> {
        let mut state = self.lock();
        let Some(previous_socket) = state.previous_socket.as_ref() else {
            return Ok(());
        };
        let rollback_socket = previous_socket.try_clone()?;
        let replacement = previous_socket.try_clone()?;
        self.endpoint.rebind(rollback_socket)?;
        state.current_socket = replacement;
        state.previous_socket = None;
        state.status = Some("reverted".to_string());
        state.reason = Some(reason.to_string());
        state.validated = false;
        state.reverts = state.reverts.saturating_add(1);
        state.cooldown_until = Some(Instant::now() + MIGRATION_COOLDOWN);
        Ok(())
    }

    fn mark_migration_failed(&self, reason: &str) {
        let mut state = self.lock();
        state.status = Some("failed".to_string());
        state.reason = Some(reason.to_string());
        state.cooldown_until = Some(Instant::now() + MIGRATION_COOLDOWN);
    }

    fn should_attempt_quic_migration(&self, state: &QuicMigrationState) -> bool {
        if !self.migrate_after_handshake {
            return false;
        }
        if state.validated || state.previous_socket.is_some() || state.reverts >= MAX_MIGRATION_REVERTS {
            return false;
        }
        state.cooldown_until.is_none_or(|cooldown_until| cooldown_until <= Instant::now())
    }
}

#[cfg(test)]
mod tests {
    use std::sync::Arc;
    use std::sync::atomic::{AtomicUsize, Ordering};

    use super::*;

    #[test]
    fn dropping_attempt_rolls_back_exactly_once() {
        let rollbacks = Arc::new(AtomicUsize::new(0));
        let captured = Arc::clone(&rollbacks);
        let attempt = MigrationAttempt::new(
            0,
            |_| {},
            move |_| {
                captured.fetch_add(1, Ordering::Relaxed);
                Ok(())
            },
        );

        drop(attempt);

        assert_eq!(rollbacks.load(Ordering::Relaxed), 1);
    }

    #[test]
    fn completing_attempt_disarms_rollback() {
        let completions = Arc::new(AtomicUsize::new(0));
        let rollbacks = Arc::new(AtomicUsize::new(0));
        let captured_completions = Arc::clone(&completions);
        let captured_rollbacks = Arc::clone(&rollbacks);
        let attempt = MigrationAttempt::new(
            0,
            move |_| {
                captured_completions.fetch_add(1, Ordering::Relaxed);
            },
            move |_| {
                captured_rollbacks.fetch_add(1, Ordering::Relaxed);
                Ok(())
            },
        );

        attempt.complete("validated");

        assert_eq!(completions.load(Ordering::Relaxed), 1);
        assert_eq!(rollbacks.load(Ordering::Relaxed), 0);
    }
}
