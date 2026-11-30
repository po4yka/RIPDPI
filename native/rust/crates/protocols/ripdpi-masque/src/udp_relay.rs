use std::collections::HashMap;
use std::io;
use std::sync::Arc;
use std::time::{Duration, Instant};

use tokio::sync::mpsc;

use crate::client::MasqueClientInner;
use crate::response::{bounded_attempt, classify_attempt_failure};
use crate::transport::h2::attempt_h2_connect_udp;
use crate::transport::h3::attempt_h3_connect_udp;
use crate::udp::MasqueUdpFlow;

const MAX_UDP_FLOWS: usize = 64;
pub(crate) const UDP_FLOW_IDLE_TIMEOUT: Duration = Duration::from_secs(120);

pub struct MasqueUdpRelay {
    pub(crate) client: Arc<MasqueClientInner>,
    pub(crate) flows: HashMap<String, MasqueUdpFlow>,
    pub(crate) incoming_tx: mpsc::Sender<(String, Vec<u8>)>,
    pub(crate) incoming_rx: mpsc::Receiver<(String, Vec<u8>)>,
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

impl MasqueUdpRelay {
    /// Sends `payload` to `target`, opening a CONNECT-UDP flow first when there is
    /// none or the proxy closed the previous one.
    ///
    /// # Cancel safety
    ///
    /// Cancel-safe: a flow is stored only after it is open; cancelling while it
    /// opens drops the half-open flow, and the payload is not sent.
    pub async fn send_to(&mut self, target: &str, payload: &[u8]) -> io::Result<()> {
        self.ensure_flow(target).await?;

        let flow = self.flows.get_mut(target).expect("flow inserted above");
        match flow.send(payload) {
            // InvalidInput rejects only this datagram; the flow stays usable.
            Err(error) if error.kind() != io::ErrorKind::InvalidInput => {
                // The carrier is dead (for example an idle QUIC timeout): replace the
                // flow so one broken tunnel does not fail the whole association.
                tracing::debug!(reason = classify_attempt_failure(&error), "MASQUE UDP flow failed, reopening it");
                self.flows.remove(target);
                let mut flow = self.open_flow(target).await?;
                let result = flow.send(payload);
                self.flows.insert(target.to_string(), flow);
                result
            }
            result => result,
        }
    }

    /// Opens a CONNECT-UDP flow to `target` when there is none or the previous
    /// one is dead. Opening can take the H3 attempt plus the H2 fallback, so a
    /// caller that bounds the datagram write should bound this step separately.
    ///
    /// # Cancel safety
    ///
    /// Cancel-safe: a flow is stored only after it is open; cancelling while it
    /// opens drops the half-open flow.
    pub async fn ensure_flow(&mut self, target: &str) -> io::Result<()> {
        if self.flows.get(target).is_some_and(MasqueUdpFlow::is_dead)
            && let Some(dead) = self.flows.remove(target)
        {
            tracing::debug!(dropped = dead.dropped_datagrams, "replacing a dead or stalled MASQUE UDP flow");
        }
        if !self.flows.contains_key(target) {
            let flow = self.open_flow(target).await?;
            make_room_for_flow(&mut self.flows, Instant::now(), MAX_UDP_FLOWS);
            self.flows.insert(target.to_string(), flow);
        }
        Ok(())
    }

    /// Receives the next datagram from any flow. While it waits, it closes
    /// flows that go idle, because an idle flow still sends QUIC keep-alives.
    ///
    /// # Cancel safety
    ///
    /// Cancel-safe: `mpsc::Receiver::recv` is cancel-safe, idle pruning is
    /// synchronous, and the flow is marked used only after a datagram is taken.
    pub async fn recv_from(&mut self) -> io::Result<(String, Vec<u8>)> {
        let received = loop {
            let Some(next_idle) = self.flows.values().map(|flow| flow.last_used + UDP_FLOW_IDLE_TIMEOUT).min() else {
                break self.incoming_rx.recv().await;
            };
            tokio::select! {
                // A queued datagram wins, so its flow is refreshed before pruning.
                biased;
                received = self.incoming_rx.recv() => break received,
                () = tokio::time::sleep_until(tokio::time::Instant::from_std(next_idle)) => {
                    prune_idle_flows(&mut self.flows, Instant::now());
                }
            }
        };
        let (target, payload) =
            received.ok_or_else(|| io::Error::new(io::ErrorKind::BrokenPipe, "MASQUE UDP relay closed"))?;
        // A receive-heavy flow is in use too; keep it out of idle and LRU eviction.
        if let Some(flow) = self.flows.get_mut(&target) {
            flow.last_used = Instant::now();
        }
        Ok((target, payload))
    }

    async fn open_flow(&self, target: &str) -> io::Result<MasqueUdpFlow> {
        let migration = &self.client.migration;
        // A Privacy Pass token is single-use: the H3 attempt consumes this
        // header, so the H2 fallback must take a fresh one.
        let mut h3_auth_header = Some(self.client.request_auth_header().await?);
        let fallback_reason = if self.client.config.use_http2_fallback && migration.h3_udp_in_cooldown().await {
            // H3 failed recently on this relay: skip the attempt so a UDP-blocked
            // path does not pay the H3 connect bound for every new target.
            "http3_udp_cooldown".to_string()
        } else {
            let terminal = std::sync::Arc::new(std::sync::Mutex::new(false));
            let terminal_attempt = &terminal;
            let h3 = self
                .client
                .attempt_with_privacy_pass_retry(h3_auth_header.take().flatten(), |header| async move {
                    bounded_attempt(
                        "MASQUE H3 CONNECT-UDP",
                        attempt_h3_connect_udp(
                            &self.client.config,
                            target,
                            header.as_ref(),
                            self.incoming_tx.clone(),
                            terminal_attempt.clone(),
                        ),
                    )
                    .await
                })
                .await;
            let error = match h3 {
                Ok(flow) => {
                    let reason = if self.client.config.quic_migrate_after_handshake {
                        Some("path_validated_after_http3_udp_connect")
                    } else {
                        Some("http3_transport_without_rebind")
                    };
                    let status =
                        if self.client.config.quic_migrate_after_handshake { "validated" } else { "not_attempted" };
                    migration.record_quic_migration_status(status, reason).await;
                    return Ok(flow);
                }
                Err(error) => error,
            };
            let reason = format!("http3_udp_connect_failed_{}", classify_attempt_failure(&error));
            if !self.client.config.use_http2_fallback || terminal.lock().map_or(true, |terminal| *terminal) {
                migration.record_quic_migration_status("failed", Some(&reason)).await;
                return Err(error);
            }
            tracing::info!(
                reason = classify_attempt_failure(&error),
                "MASQUE H3 UDP connect failed, falling back to HTTP/2"
            );
            if is_h3_transport_failure(&error) {
                migration.arm_h3_udp_cooldown().await;
            }
            reason
        };
        let h2_auth_header = match h3_auth_header {
            Some(unused) => unused,
            None => self.client.request_auth_header().await?,
        };
        let h2 = self
            .client
            .attempt_with_privacy_pass_retry(h2_auth_header, |header| async move {
                bounded_attempt(
                    "MASQUE H2 CONNECT-UDP",
                    attempt_h2_connect_udp(&self.client.config, target, header.as_ref(), self.incoming_tx.clone()),
                )
                .await
            })
            .await;
        match h2 {
            Ok(flow) => {
                migration.record_quic_migration_status("http2_fallback", Some(&fallback_reason)).await;
                Ok(flow)
            }
            Err(fallback_error) => {
                migration
                    .record_quic_migration_status("failed", Some("http3_udp_connect_failed_and_http2_fallback_failed"))
                    .await;
                Err(fallback_error)
            }
        }
    }

    pub fn quic_migration_snapshot(&self) -> (Option<String>, Option<String>) {
        self.client.migration.quic_migration_snapshot()
    }

    pub fn quic_path_snapshot(&self, target: &str) -> Option<MasqueQuicPathSnapshot> {
        let connection = self.flows.get(target)?.path_connection.as_ref()?;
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

/// Whether an H3 attempt failed in its transport (QUIC handshake, UDP blocked,
/// timeout) rather than by a proxy answer about this request (refused target,
/// auth error, malformed response). Only a transport failure says H3 is
/// unusable on this path for other targets.
fn is_h3_transport_failure(error: &io::Error) -> bool {
    !matches!(error.kind(), io::ErrorKind::PermissionDenied | io::ErrorKind::InvalidInput | io::ErrorKind::InvalidData)
}

fn prune_idle_flows(flows: &mut HashMap<String, MasqueUdpFlow>, now: Instant) {
    flows.retain(|_, flow| now.saturating_duration_since(flow.last_used) < UDP_FLOW_IDLE_TIMEOUT);
}

fn make_room_for_flow(flows: &mut HashMap<String, MasqueUdpFlow>, now: Instant, max_flows: usize) {
    prune_idle_flows(flows, now);
    while flows.len() >= max_flows {
        let Some(oldest) = flows.iter().min_by_key(|(_, flow)| flow.last_used).map(|(target, _)| target.clone()) else {
            break;
        };
        flows.remove(&oldest);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::udp::tests::test_flow;

    #[tokio::test]
    async fn flow_limit_evicts_idle_then_least_recently_used_targets() {
        let mut flows = HashMap::new();
        let now = Instant::now();
        flows.insert("idle".to_string(), test_flow(now - UDP_FLOW_IDLE_TIMEOUT));
        flows.insert("old".to_string(), test_flow(now - Duration::from_secs(2)));
        flows.insert("recent".to_string(), test_flow(now - Duration::from_secs(1)));

        make_room_for_flow(&mut flows, now, 2);

        assert_eq!(flows.len(), 1);
        assert!(flows.contains_key("recent"));
    }

    #[tokio::test]
    async fn flow_limit_never_retains_more_than_the_configured_capacity() {
        let mut flows = HashMap::new();
        let now = Instant::now();
        for index in 0..=MAX_UDP_FLOWS {
            flows.insert(index.to_string(), test_flow(now));
        }

        make_room_for_flow(&mut flows, now, MAX_UDP_FLOWS);

        assert!(flows.len() < MAX_UDP_FLOWS);
    }
}
