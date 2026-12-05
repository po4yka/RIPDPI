use crate::failure::FailureClass;
use crate::model::config::{DesyncGroup, FirstResponseSettings, RotationPolicy};
use crate::protocol_payload::FirstResponseBoundaryTracker;
use std::time::{Duration, Instant};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum RotationFailureReason {
    ResponseClassified(FailureClass),
    Retransmissions,
    Transport(FailureClass),
}

impl RotationFailureReason {
    fn as_str(self) -> &'static str {
        match self {
            Self::ResponseClassified(FailureClass::Redirect) => "redirect",
            Self::ResponseClassified(FailureClass::TlsAlert) => "tls_alert",
            Self::ResponseClassified(FailureClass::TcpReset) => "tcp_reset",
            Self::ResponseClassified(FailureClass::SilentDrop) => "silent_drop",
            Self::ResponseClassified(FailureClass::HttpBlockpage) => "http_blockpage",
            Self::ResponseClassified(FailureClass::TlsHandshakeFailure) => "tls_handshake_failure",
            Self::ResponseClassified(_) => "classified_failure",
            Self::Retransmissions => "retransmissions",
            Self::Transport(FailureClass::TcpReset) => "tcp_reset",
            Self::Transport(FailureClass::SilentDrop) => "silent_drop",
            Self::Transport(_) => "transport_failure",
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum RoundOutcome {
    Delivered { stream_start: usize, retrans_delta: u32 },
    Inconclusive,
    Failure { reason: RotationFailureReason, retrans_delta: u32 },
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct RoundVerdict {
    pub request_bytes: Vec<u8>,
    pub response_bytes: Vec<u8>,
    pub classification_bytes: Option<Vec<u8>>,
    pub retrans_baseline: Option<u32>,
    pub stream_start: usize,
    pub inconclusive: bool,
    pub invalid_alert: bool,
    pub neutral_http: bool,
}

struct RoundObservation {
    round: u32,
    stream_start: usize,
    request_bytes: Vec<u8>,
    response_bytes: Vec<u8>,
    tls_tracker: FirstResponseBoundaryTracker,
    retrans_baseline: Option<u32>,
    inspection_started: Instant,
}

impl RoundObservation {
    /// The content window does not revoke ownership of an independent transport failure.
    fn response_is_inconclusive(&self) -> bool {
        self.tls_tracker.inspection_exhausted(&self.response_bytes)
            || self.tls_tracker.inspection_timeout().is_some_and(|timeout| self.inspection_started.elapsed() >= timeout)
    }
}

pub struct CircularTcpRotationController {
    base_group: DesyncGroup,
    policy: RotationPolicy,
    active_candidate_index: Option<usize>,
    pending_advance: bool,
    consecutive_failures: usize,
    consecutive_rsts: u32,
    last_failure_at: Option<Instant>,
    observed_round: Option<RoundObservation>,
    desync_suppressed: bool,
}

impl CircularTcpRotationController {
    pub fn new(base_group: DesyncGroup, policy: RotationPolicy) -> Option<Self> {
        (!policy.candidates.is_empty()).then_some(Self {
            base_group,
            policy,
            active_candidate_index: None,
            pending_advance: false,
            consecutive_failures: 0,
            consecutive_rsts: 0,
            last_failure_at: None,
            observed_round: None,
            desync_suppressed: false,
        })
    }

    fn current_group(&self) -> DesyncGroup {
        let mut group = self.base_group.clone();
        if let Some(index) = self.active_candidate_index {
            group.actions.tcp_chain = self.policy.candidates[index].tcp_chain.clone();
        }
        group
    }

    pub fn current_send_group(&self) -> DesyncGroup {
        let mut group = self.current_group();
        if self.desync_suppressed {
            group.actions.tcp_chain.clear();
        }
        // Rotation switches the chain for later rounds of the same connection,
        // so an unfiltered group must not fall back to the first-round default.
        if group.activation_filter().is_none_or(|filter| filter.round.is_none()) {
            group.set_round_activation(Some(ripdpi_config::NumericRange::new(1, i64::MAX)));
        }
        group
    }

    fn retransmission_failure_matches_observation(&self, stream_start: usize, retrans_delta: u32) -> bool {
        stream_start < self.policy.seq as usize && retrans_delta >= self.policy.retrans
    }

    fn current_family(&self) -> &'static str {
        ripdpi_desync_runtime::primary_tcp_strategy_family(&self.current_group()).unwrap_or("plain")
    }

    fn advance_target_index(&self) -> usize {
        match self.active_candidate_index {
            Some(index) => (index + 1) % self.policy.candidates.len(),
            None => 0,
        }
    }

    fn candidate_family(&self, index: usize) -> &'static str {
        let mut group = self.base_group.clone();
        group.actions.tcp_chain = self.policy.candidates[index].tcp_chain.clone();
        ripdpi_desync_runtime::primary_tcp_strategy_family(&group).unwrap_or("plain")
    }

    pub fn rotate_if_pending(&mut self, host: Option<&str>, target: Option<std::net::SocketAddr>, round: u32) {
        if !self.pending_advance {
            return;
        }
        let next_index = self.advance_target_index();
        let previous = self.current_family();
        let next = self.candidate_family(next_index);
        let wrapped =
            matches!(self.active_candidate_index, Some(current) if current + 1 >= self.policy.candidates.len());
        self.active_candidate_index = Some(next_index);
        self.pending_advance = false;
        self.desync_suppressed = false;
        tracing::info!(
            host = host.unwrap_or(""),
            target = target.map_or_default(|value| value.to_string()),
            from_family = previous,
            to_family = next,
            round,
            wrapped,
            "circular tcp rotation advance"
        );
        if wrapped {
            tracing::info!(
                host = host.unwrap_or(""),
                target = target.map_or_default(|value| value.to_string()),
                from_family = previous,
                to_family = next,
                round,
                "circular tcp rotation wraparound"
            );
        }
    }

    pub fn start_round(
        &mut self,
        first_response: FirstResponseSettings,
        round: u32,
        stream_start: usize,
        request_chunk: &[u8],
        retrans_baseline: Option<u32>,
        host: Option<&str>,
        target: Option<std::net::SocketAddr>,
    ) {
        self.rotate_if_pending(host, target, round);
        if stream_start >= self.policy.seq as usize {
            self.observed_round = None;
            return;
        }
        self.observed_round = Some(RoundObservation {
            round,
            stream_start,
            request_bytes: request_chunk.to_vec(),
            response_bytes: Vec::new(),
            tls_tracker: FirstResponseBoundaryTracker::for_request(request_chunk, first_response),
            retrans_baseline,
            inspection_started: Instant::now(),
        });
    }

    pub fn append_request_chunk(&mut self, first_response: FirstResponseSettings, round: u32, request_chunk: &[u8]) {
        let observed_stream_end = self.policy.seq as usize;
        let Some(observation) = self.observed_round.as_mut() else {
            return;
        };
        if observation.round != round {
            return;
        }
        // Keep only the request bytes inside the observed stream window, so a long upload
        // that gets no early response is not copied into memory.
        let room = observed_stream_end
            .saturating_sub(observation.stream_start)
            .saturating_sub(observation.request_bytes.len());
        if room == 0 {
            return;
        }
        observation.request_bytes.extend_from_slice(&request_chunk[..request_chunk.len().min(room)]);
        observation.tls_tracker = FirstResponseBoundaryTracker::for_request(&observation.request_bytes, first_response);
        observation.tls_tracker.observe(&observation.response_bytes);
    }

    pub fn observe_response_chunk(&mut self, chunk: &[u8]) -> bool {
        let Some(observation) = self.observed_round.as_mut() else {
            return false;
        };
        let available =
            observation.tls_tracker.inspection_bytes_limit().saturating_sub(observation.response_bytes.len());
        let bytes = &chunk[..chunk.len().min(available)];
        observation.response_bytes.extend_from_slice(bytes);
        observation.tls_tracker.observe(bytes);
        !observation.tls_tracker.waiting_for_response(&observation.response_bytes)
            || observation.response_is_inconclusive()
    }

    pub fn finish_http_response_on_eof(&mut self) -> bool {
        self.observed_round.as_mut().is_some_and(|observed| observed.tls_tracker.finish_http_on_eof())
    }

    pub fn observed_round_retrans_baseline(&self) -> Option<Option<u32>> {
        self.observed_round.as_ref().map(|observed| observed.retrans_baseline)
    }

    pub fn round_verdict(&self) -> Option<RoundVerdict> {
        let observed = self.observed_round.as_ref()?;
        let inconclusive = observed.response_is_inconclusive();
        Some(RoundVerdict {
            request_bytes: observed.request_bytes.clone(),
            response_bytes: observed.response_bytes.clone(),
            classification_bytes: if !inconclusive || observed.tls_tracker.inspecting_http() {
                observed.tls_tracker.classification_bytes(&observed.response_bytes, !inconclusive).map(<[u8]>::to_vec)
            } else {
                None
            },
            retrans_baseline: observed.retrans_baseline,
            stream_start: observed.stream_start,
            inconclusive,
            invalid_alert: observed.tls_tracker.invalid_alert(&observed.response_bytes),
            neutral_http: observed.tls_tracker.neutral_http(),
        })
    }

    pub fn observe_round_outcome(
        &mut self,
        host: Option<&str>,
        target: Option<std::net::SocketAddr>,
        outcome: RoundOutcome,
    ) {
        match outcome {
            RoundOutcome::Delivered { stream_start, retrans_delta } => {
                if self.retransmission_failure_matches_observation(stream_start, retrans_delta) {
                    self.observe_round_failure(host, target, RotationFailureReason::Retransmissions, retrans_delta);
                } else {
                    self.observe_round_success();
                }
            }
            RoundOutcome::Inconclusive => self.observed_round = None,
            RoundOutcome::Failure { reason, retrans_delta } => {
                self.observe_round_failure(host, target, reason, retrans_delta);
            }
        }
    }

    fn observe_round_success(&mut self) {
        self.consecutive_failures = 0;
        self.consecutive_rsts = 0;
        self.last_failure_at = None;
        self.observed_round = None;
        self.desync_suppressed = false;
    }

    fn observe_round_failure(
        &mut self,
        host: Option<&str>,
        target: Option<std::net::SocketAddr>,
        reason: RotationFailureReason,
        retrans_delta: u32,
    ) {
        if self
            .last_failure_at
            .is_some_and(|previous| previous.elapsed() > Duration::from_secs(self.policy.time_secs.max(1)))
        {
            self.consecutive_failures = 0;
            self.consecutive_rsts = 0;
        }
        self.last_failure_at = Some(Instant::now());
        self.consecutive_failures = self.consecutive_failures.saturating_add(1);
        if matches!(
            reason,
            RotationFailureReason::ResponseClassified(FailureClass::TcpReset)
                | RotationFailureReason::Transport(FailureClass::TcpReset)
        ) {
            self.consecutive_rsts = self.consecutive_rsts.saturating_add(1);
        }
        let should_rotate = retrans_delta >= self.policy.retrans
            || self.consecutive_failures >= self.policy.fails
            || self.consecutive_rsts >= self.policy.rst;
        if should_rotate && !self.pending_advance {
            let from_family = self.current_family();
            let to_family = self.candidate_family(self.advance_target_index());
            tracing::info!(
                host = host.unwrap_or(""),
                target = target.map_or_default(|value| value.to_string()),
                from_family,
                to_family,
                reason = reason.as_str(),
                round = self.observed_round.as_ref().map_or_default(|value| value.round),
                retrans_delta,
                fail_count = self.consecutive_failures,
                rst_count = self.consecutive_rsts,
                "circular tcp rotation trigger"
            );
            self.pending_advance = true;
            if self.policy.cancel_on_failure {
                self.desync_suppressed = true;
            }
        }
        self.observed_round = None;
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::model::config::{
        OffsetBase, OffsetExpr, RotationCandidate, RuntimeConfig, TcpChainStep, TcpChainStepKind,
        first_response_settings,
    };

    fn rotation_controller() -> CircularTcpRotationController {
        let mut group = DesyncGroup::new(0);
        group.actions.tcp_chain = vec![
            TcpChainStep::new(TcpChainStepKind::TlsRec, OffsetExpr::tls_marker(OffsetBase::ExtLen, 0)),
            TcpChainStep::new(TcpChainStepKind::Split, OffsetExpr::host(2)),
        ];
        CircularTcpRotationController::new(
            group,
            RotationPolicy {
                candidates: vec![
                    RotationCandidate {
                        tcp_chain: vec![TcpChainStep::new(
                            TcpChainStepKind::HostFake,
                            OffsetExpr::marker(OffsetBase::EndHost, 8),
                        )],
                    },
                    RotationCandidate {
                        tcp_chain: vec![TcpChainStep::new(TcpChainStepKind::Fake, OffsetExpr::host(1))],
                    },
                ],
                ..RotationPolicy::default()
            },
        )
        .expect("rotation controller")
    }

    #[test]
    fn dpi38_http_response_framing_survives_outbound_continuation() {
        let config = RuntimeConfig::default();
        let mut controller = rotation_controller();
        controller.start_round(first_response_settings(&config), 1, 0, b"GET / HTTP/1.1\r\n\r\n", None, None, None);
        assert!(!controller.observe_response_chunk(b"HTTP/1.1 200 OK\r\nContent-Length: 4\r\n\r\nab"));
        controller.append_request_chunk(first_response_settings(&config), 1, b"continuation");
        assert!(!controller.observe_response_chunk(b"c"), "three body bytes do not complete Content-Length 4");
        assert!(controller.observe_response_chunk(b"d"));
        let observed = controller.observed_round.as_ref().expect("owned complete response");
        assert_eq!(
            observed.tls_tracker.classification_bytes(&observed.response_bytes, true),
            Some(b"HTTP/1.1 200 OK\r\nContent-Length: 4\r\n\r\nabcd".as_slice())
        );
    }

    #[test]
    fn send_group_applies_to_later_rounds() {
        let controller = rotation_controller();
        let group = controller.current_send_group();
        let context = ripdpi_desync::ActivationContext {
            round: 3,
            payload_size: 16,
            stream_start: 64,
            stream_end: 79,
            seqovl_supported: false,
            transport: ripdpi_desync::ActivationTransport::Tcp,
            tcp_segment_hint: None,
            tcp_state: ripdpi_desync::ActivationTcpState::default(),
            resolved_fake_ttl: None,
            adaptive: ripdpi_desync::AdaptivePlannerHints::default(),
        };

        assert!(ripdpi_desync::tcp_group_activation_matches(&group, context));
    }

    #[test]
    fn retransmission_failure_advances_on_next_round() {
        let mut controller = rotation_controller();
        let config = RuntimeConfig::default();

        controller.start_round(
            first_response_settings(&config),
            2,
            0,
            b"GET / HTTP/1.1\r\n",
            Some(1),
            Some("example.org"),
            None,
        );
        controller.observe_round_failure(Some("example.org"), None, RotationFailureReason::Retransmissions, 3);
        assert!(controller.pending_advance);
        assert_eq!(controller.consecutive_failures, 1);

        controller.start_round(
            first_response_settings(&config),
            3,
            128,
            b"GET / HTTP/1.1\r\n",
            Some(4),
            Some("example.org"),
            None,
        );

        assert_eq!(controller.active_candidate_index, Some(0));
        assert!(!controller.pending_advance);
    }

    #[test]
    fn request_observation_stops_at_the_observed_stream_window() {
        let mut controller = rotation_controller();
        let settings = first_response_settings(&RuntimeConfig::default());
        let window = controller.policy.seq as usize;
        let chunk = vec![b'a'; 16 * 1024];

        controller.start_round(settings, 2, 1024, &chunk, None, Some("example.org"), None);
        for _ in 0..64 {
            controller.append_request_chunk(settings, 2, &chunk);
        }

        let observed = controller.observed_round.as_ref().expect("round observed");
        assert_eq!(observed.request_bytes.len(), window - 1024);
    }

    #[test]
    fn success_clears_failure_window() {
        let mut controller = rotation_controller();
        controller.consecutive_failures = 2;
        controller.consecutive_rsts = 1;
        controller.last_failure_at = Some(Instant::now());

        controller.observe_round_success();

        assert_eq!(controller.consecutive_failures, 0);
        assert_eq!(controller.consecutive_rsts, 0);
        assert!(controller.last_failure_at.is_none());
    }

    #[test]
    fn reset_failure_rotates_on_next_round() {
        let mut controller = rotation_controller();
        let config = RuntimeConfig::default();

        controller.start_round(
            first_response_settings(&config),
            2,
            0,
            b"GET / HTTP/1.1\r\n",
            Some(0),
            Some("example.org"),
            None,
        );
        controller.observe_round_failure(
            Some("example.org"),
            None,
            RotationFailureReason::Transport(FailureClass::TcpReset),
            0,
        );
        assert!(controller.pending_advance);

        controller.start_round(
            first_response_settings(&config),
            3,
            64,
            b"GET / HTTP/1.1\r\n",
            Some(0),
            Some("example.org"),
            None,
        );

        assert_eq!(controller.active_candidate_index, Some(0));
    }

    #[test]
    fn wraps_back_to_first_candidate() {
        let mut controller = rotation_controller();
        controller.active_candidate_index = Some(1);
        controller.pending_advance = true;

        controller.rotate_if_pending(Some("example.org"), None, 4);

        assert_eq!(controller.active_candidate_index, Some(0));
        assert!(!controller.pending_advance);
    }
}
