use std::io;
use std::net::{SocketAddr, UdpSocket};
use std::thread;
use std::time::Duration;

use ripdpi_desync::DesyncAction;
use ripdpi_runtime_decision_ports::adaptive_ports::{EvolutionAttempt, EvolutionHintContext, ResolvedAdaptiveHints};

use crate::platform;

pub use ripdpi_desync::ActivationTransport;
pub type UdpDesyncAction = DesyncAction;

pub use ripdpi_packets::{
    QuicClientHello, QuicClientHelloTracker, QuicInitialResponseContext, QuicInitialResponseDisposition,
    classify_quic_initial_response_context, parse_quic_initial_response_context,
};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct UdpExecutionOutcome {
    pub attempted_actions: usize,
    pub completed_actions: usize,
    pub real_writes_committed: usize,
    pub payload_bytes_committed: usize,
    pub technique_actions_completed: usize,
    pub ipv6_extension_profile: Option<ripdpi_runtime_api::DesyncUdpIpv6ExtensionProfile>,
    pub fallback_reason: Option<UdpExecutionFallbackReason>,
}

#[derive(Debug)]
pub struct UdpExecutionError {
    source: io::Error,
    pub outcome: UdpExecutionOutcome,
}

impl UdpExecutionError {
    pub fn into_io_error(self) -> io::Error {
        self.source
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum UdpExecutionFallbackReason {
    RelayPathSkippedPacketMutation,
    IpFragmentationFallback,
    PreludeWriteFailed,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
struct UdpActionOutcome {
    real_writes_committed: usize,
    payload_bytes_committed: usize,
    technique_action_completed: bool,
    ipv6_extension_profile: Option<ripdpi_runtime_api::DesyncUdpIpv6ExtensionProfile>,
    fallback_reason: Option<UdpExecutionFallbackReason>,
}

#[derive(Clone)]
pub struct UdpDesyncPlanner {
    config: ripdpi_config::RuntimeConfig,
}

pub fn udp_desync_planner(config: &ripdpi_config::RuntimeConfig) -> UdpDesyncPlanner {
    UdpDesyncPlanner { config: config.clone() }
}

#[derive(Clone, Copy)]
pub struct UdpActionExecContext<'a> {
    pub upstream: &'a UdpSocket,
    pub target: SocketAddr,
    pub default_ttl: u8,
    pub protect_path: Option<&'a str>,
    pub ip_id_mode: Option<ripdpi_packets::IpIdMode>,
    /// When `true`, the upstream socket is connected to a SOCKS5 UDP relay
    /// endpoint (not the final target directly). Every datagram written to it
    /// must therefore be wrapped in an RFC 1928 UDP request header addressing
    /// [`UdpActionExecContext::target`]; raw IP-fragmented egress is bypassed
    /// because the relay reassembles and re-emits to the target itself.
    pub socks_udp_frame: bool,
}

/// Prepend the RFC 1928 UDP request header (`RSV=0, FRAG=0, ATYP, DST.ADDR,
/// DST.PORT`) addressing `target` to `payload`, producing the datagram body a
/// SOCKS5 UDP relay expects.
fn frame_socks5_udp_datagram(target: SocketAddr, payload: &[u8]) -> Vec<u8> {
    let mut packet = Vec::with_capacity(payload.len() + 22);
    packet.extend_from_slice(&[0, 0, 0]);
    match target {
        SocketAddr::V4(addr) => {
            packet.push(0x01);
            packet.extend_from_slice(&addr.ip().octets());
            packet.extend_from_slice(&addr.port().to_be_bytes());
        }
        SocketAddr::V6(addr) => {
            packet.push(0x04);
            packet.extend_from_slice(&addr.ip().octets());
            packet.extend_from_slice(&addr.port().to_be_bytes());
        }
    }
    packet.extend_from_slice(payload);
    packet
}

pub struct UdpDesyncPlanContext<'a> {
    pub planner: &'a UdpDesyncPlanner,
    pub runtime_context: Option<&'a ripdpi_proxy_config::ProxyRuntimeContext>,
    pub telemetry: Option<&'a dyn ripdpi_runtime_api::RuntimeTelemetrySink>,
    pub adaptive_hints: &'a dyn ripdpi_runtime_decision_ports::adaptive_ports::AdaptiveHintPort,
}

pub struct UdpDesyncPlanRequest<'a> {
    pub evolution_attempt: Option<EvolutionAttempt>,
    pub group_index: usize,
    pub payload: &'a [u8],
    pub progress: ripdpi_session::OutboundProgress,
    pub host: Option<&'a str>,
    pub target: SocketAddr,
    pub default_ttl: u8,
}

pub fn plan_udp_actions(
    group: &ripdpi_config::DesyncGroup,
    payload: &[u8],
    default_ttl: u8,
    activation: ripdpi_desync::ActivationContext,
) -> Vec<UdpDesyncAction> {
    ripdpi_desync::plan_udp(group, payload, default_ttl, activation)
}

pub struct UdpDesyncPlan {
    pub actions: Vec<UdpDesyncAction>,
    pub evolution_attempt: Option<EvolutionAttempt>,
}

pub fn plan_udp_actions_for_runtime(
    context: UdpDesyncPlanContext<'_>,
    request: UdpDesyncPlanRequest<'_>,
) -> io::Result<UdpDesyncPlan> {
    let config = &context.planner.config;
    let group = crate::model::config::selected_desync_group(config, request.group_index)
        .ok_or_else(|| io::Error::other("missing udp route group"))?;
    let resolved_fake_ttl = context.adaptive_hints.resolve_fake_ttl(
        ripdpi_runtime_services::decision_helpers::network_scope_key(config),
        request.group_index,
        request.target,
        request.host,
        group,
    )?;
    let resolved_fake_ttl = resolved_fake_ttl.map(|attempt| attempt.ttl);
    let resolved = resolve_udp_hints_for_runtime(&context, &request, group)?;
    let adaptive_hints = resolved.hints;
    let morph_policy = crate::model::proxy_config::morph_policy(context.runtime_context);
    crate::model::proxy_config::emit_morph_hint_applied(
        context.telemetry,
        morph_policy,
        request.target,
        crate::model::proxy_config::udp_morph_hint_family(morph_policy, adaptive_hints),
    );
    let activation = crate::desync_platform::activation_context_from_progress(
        request.progress,
        ActivationTransport::Udp,
        Some(request.payload),
        None,
        None,
        resolved_fake_ttl,
        adaptive_hints,
    );
    Ok(UdpDesyncPlan {
        actions: plan_udp_actions(group, request.payload, request.default_ttl, activation),
        evolution_attempt: resolved.evolution_attempt,
    })
}

fn resolve_udp_hints_for_runtime(
    context: &UdpDesyncPlanContext<'_>,
    request: &UdpDesyncPlanRequest<'_>,
    group: &ripdpi_config::DesyncGroup,
) -> io::Result<ResolvedAdaptiveHints> {
    let config = &context.planner.config;
    if config.adaptive.strategy_evolution {
        return context.adaptive_hints.resolve_udp_hints_with_evolver(
            config,
            EvolutionHintContext {
                runtime_context: context.runtime_context,
                existing_attempt: request.evolution_attempt,
            },
            request.group_index,
            request.target,
            request.host,
            group,
            request.payload,
        );
    }

    let scope_key = ripdpi_runtime_services::decision_helpers::network_scope_key(config);
    let hints = context.adaptive_hints.resolve_udp_hints(
        scope_key,
        request.group_index,
        request.target,
        request.host,
        group,
        request.payload,
    )?;
    let capability = ripdpi_runtime_services::decision_helpers::direct_path_capability_for_route(
        context.runtime_context,
        request.host,
        request.target,
    );
    let merged = ripdpi_runtime_services::decision_helpers::merge_udp_hints_with_capability(hints, capability);
    if hints.udp_burst_profile != merged.udp_burst_profile || hints.quic_fake_profile != merged.quic_fake_profile {
        crate::model::proxy_config::emit_morph_rollback(
            context.telemetry,
            crate::model::proxy_config::morph_policy(context.runtime_context),
            request.target,
            "direct_path_capability_downgrade",
        );
    }
    Ok(ResolvedAdaptiveHints { hints: merged, evolution_attempt: request.evolution_attempt })
}

pub fn execute_udp_actions(
    ctx: UdpActionExecContext<'_>,
    actions: &[UdpDesyncAction],
    logical_payload: &[u8],
) -> Result<UdpExecutionOutcome, UdpExecutionError> {
    let mut outcome = UdpExecutionOutcome {
        attempted_actions: actions.len(),
        completed_actions: 0,
        real_writes_committed: 0,
        payload_bytes_committed: 0,
        technique_actions_completed: 0,
        ipv6_extension_profile: None,
        fallback_reason: None,
    };
    // Through a SOCKS5 UDP relay no low TTL drops a decoy before the target: the relay
    // forwards every datagram at full TTL. Send only the real payload when the plan has it.
    // Only the last write carrying the payload is the real one; earlier equal writes are decoys.
    let real_index = actions.iter().rposition(|action| udp_write_bytes(action) == Some(logical_payload));
    let skip_decoys = ctx.socks_udp_frame && real_index.is_some();
    let mut ttl_changed = false;
    for (index, action) in actions.iter().enumerate() {
        let is_real = Some(index) == real_index;
        if skip_decoys && !is_real && udp_write_bytes(action).is_some() {
            outcome.completed_actions = outcome.completed_actions.saturating_add(1);
            outcome.fallback_reason.get_or_insert(UdpExecutionFallbackReason::RelayPathSkippedPacketMutation);
            continue;
        }
        let action_outcome = match execute_udp_action(ctx, action, is_real) {
            Ok(action_outcome) => action_outcome,
            Err(source)
                if real_index.is_some()
                    && !is_real
                    && matches!(action, DesyncAction::WriteIpFragmentedUdp { .. })
                    && is_decoy_local_send_error(&source) =>
            {
                // A failed decoy must not cost the real datagram: a later SetTtl restores the TTL.
                // It is not counted as completed, so it stays out of `technique_actions_completed`.
                tracing::debug!(%source, "UDP desync decoy write failed; skipping decoy");
                continue;
            }
            Err(source) => {
                if matches!(action, DesyncAction::Write(_))
                    && real_index.is_some_and(|real| index < real)
                    && is_decoy_local_send_error(&source)
                    && (!ttl_changed || ctx.default_ttl != 0)
                {
                    outcome.fallback_reason = Some(UdpExecutionFallbackReason::PreludeWriteFailed);
                    if ttl_changed {
                        set_socket_ttl(ctx, ctx.default_ttl).map_err(|source| UdpExecutionError { source, outcome })?;
                    }
                    let original = execute_udp_write_action(ctx, logical_payload, true)
                        .map_err(|source| UdpExecutionError { source, outcome })?;
                    outcome.completed_actions = outcome.completed_actions.saturating_add(1);
                    outcome.real_writes_committed = original.real_writes_committed;
                    outcome.payload_bytes_committed = original.payload_bytes_committed;
                    return Ok(outcome);
                }
                if ttl_changed && ctx.default_ttl != 0 {
                    // Best effort: do not leave a decoy TTL on the socket for later datagrams of the flow.
                    if let Err(restore_error) = set_socket_ttl(ctx, ctx.default_ttl) {
                        tracing::warn!(%restore_error, "UDP desync could not restore the default TTL after a failed action");
                    }
                }
                return Err(UdpExecutionError { source, outcome });
            }
        };
        ttl_changed |= !ctx.socks_udp_frame && matches!(action, DesyncAction::SetTtl(_));
        outcome.completed_actions = outcome.completed_actions.saturating_add(1);
        outcome.real_writes_committed =
            outcome.real_writes_committed.saturating_add(action_outcome.real_writes_committed);
        outcome.payload_bytes_committed =
            outcome.payload_bytes_committed.saturating_add(action_outcome.payload_bytes_committed);
        outcome.technique_actions_completed =
            outcome.technique_actions_completed.saturating_add(usize::from(action_outcome.technique_action_completed));
        if action_outcome.ipv6_extension_profile.is_some() {
            outcome.ipv6_extension_profile = action_outcome.ipv6_extension_profile;
        }
        if outcome.fallback_reason.is_none() {
            outcome.fallback_reason = action_outcome.fallback_reason;
        }
    }
    Ok(outcome)
}

fn udp_write_bytes(action: &UdpDesyncAction) -> Option<&[u8]> {
    match action {
        DesyncAction::Write(bytes) | DesyncAction::WriteIpFragmentedUdp { bytes, .. } => Some(bytes),
        _ => None,
    }
}

/// Executes a validated Lua datagram replacement as real payload.
/// Header mutations and multiple datagrams are rejected before the first send.
pub fn execute_udp_payload_plan(
    ctx: UdpActionExecContext<'_>,
    plan: &ripdpi_strategy_trait::DesyncPlan,
) -> Result<UdpExecutionOutcome, UdpExecutionError> {
    let mut outcome = UdpExecutionOutcome {
        attempted_actions: plan.actions.len(),
        completed_actions: 0,
        real_writes_committed: 0,
        payload_bytes_committed: 0,
        technique_actions_completed: 0,
        ipv6_extension_profile: None,
        fallback_reason: None,
    };
    let bytes = match plan.actions.as_slice() {
        [] if plan.verdict == ripdpi_strategy_trait::StrategyVerdict::Drop => return Ok(outcome),
        [ripdpi_strategy_trait::DesyncAction::Write(bytes)] => bytes,
        _ => {
            return Err(UdpExecutionError {
                source: io::Error::new(io::ErrorKind::InvalidData, "unsupported Lua datagram plan"),
                outcome,
            });
        }
    };
    let action = execute_udp_write_action(ctx, bytes, true).map_err(|source| UdpExecutionError { source, outcome })?;
    outcome.completed_actions = 1;
    outcome.real_writes_committed = action.real_writes_committed;
    outcome.payload_bytes_committed = action.payload_bytes_committed;
    outcome.technique_actions_completed = 1;
    Ok(outcome)
}

fn execute_udp_action(
    ctx: UdpActionExecContext<'_>,
    action: &UdpDesyncAction,
    is_real: bool,
) -> io::Result<UdpActionOutcome> {
    match action {
        DesyncAction::Write(bytes) => execute_udp_write_action(ctx, bytes, is_real),
        DesyncAction::WriteIpFragmentedUdp { bytes, split_offset, disorder, ipv6_ext } => {
            execute_udp_fragmented_write_action(ctx, bytes, *split_offset, *disorder, *ipv6_ext, is_real)
        }
        DesyncAction::SetTtl(ttl) => execute_udp_ttl_action(ctx, *ttl),
        DesyncAction::Delay(ms) => execute_udp_delay_action(*ms),
        DesyncAction::RestoreDefaultTtl
        | DesyncAction::WriteIpFragmentedTcp { .. }
        | DesyncAction::WriteUrgent { .. }
        | DesyncAction::SetMd5Sig { .. }
        | DesyncAction::AttachDropSack
        | DesyncAction::DetachDropSack
        | DesyncAction::AwaitWritable
        | DesyncAction::SetWindowClamp(_)
        | DesyncAction::RestoreWindowClamp
        | DesyncAction::SetWsize { .. }
        | DesyncAction::RestoreWsize
        | DesyncAction::SendFakeRst
        | DesyncAction::WriteSeqOverlap { .. } => Ok(UdpActionOutcome {
            real_writes_committed: 0,
            payload_bytes_committed: 0,
            technique_action_completed: false,
            ipv6_extension_profile: None,
            fallback_reason: None,
        }),
    }
}

fn execute_udp_write_action(
    ctx: UdpActionExecContext<'_>,
    bytes: &[u8],
    logical_payload: bool,
) -> io::Result<UdpActionOutcome> {
    if ctx.socks_udp_frame {
        ctx.upstream.send(&frame_socks5_udp_datagram(ctx.target, bytes))?;
    } else {
        ctx.upstream.send(bytes)?;
    }
    Ok(UdpActionOutcome {
        real_writes_committed: usize::from(logical_payload),
        payload_bytes_committed: if logical_payload { bytes.len() } else { 0 },
        technique_action_completed: !logical_payload,
        ipv6_extension_profile: None,
        fallback_reason: None,
    })
}

fn execute_udp_fragmented_write_action(
    ctx: UdpActionExecContext<'_>,
    bytes: &[u8],
    split_offset: usize,
    disorder: bool,
    ipv6_ext: crate::ip_fragmentation::Ipv6ExtHeaders,
    logical_payload: bool,
) -> io::Result<UdpActionOutcome> {
    // Raw IP fragmentation targets the final destination directly; through a
    // SOCKS5 UDP relay that path is meaningless, so fall back to a single
    // RFC 1928-framed datagram that the relay forwards to the target.
    if ctx.socks_udp_frame {
        let mut outcome = execute_udp_write_action(ctx, bytes, logical_payload)?;
        outcome.fallback_reason = Some(UdpExecutionFallbackReason::RelayPathSkippedPacketMutation);
        return Ok(outcome);
    }
    let fallback_reason = match platform::raw_packet::send_ip_fragmented_udp(
        ctx.upstream,
        ctx.target,
        bytes,
        split_offset,
        ctx.default_ttl,
        ctx.protect_path,
        disorder,
        ipv6_ext,
        ctx.ip_id_mode,
    ) {
        Ok(()) => None,
        Err(err) if should_fallback_ipfrag_udp_error(&err) => {
            ctx.upstream.send(bytes)?;
            Some(UdpExecutionFallbackReason::IpFragmentationFallback)
        }
        Err(err) => return Err(err),
    };
    Ok(UdpActionOutcome {
        real_writes_committed: usize::from(logical_payload),
        payload_bytes_committed: if logical_payload { bytes.len() } else { 0 },
        technique_action_completed: true,
        ipv6_extension_profile: applied_ipv6_extension_profile(ctx.target, ipv6_ext, fallback_reason),
        fallback_reason,
    })
}

fn execute_udp_ttl_action(ctx: UdpActionExecContext<'_>, ttl: u8) -> io::Result<UdpActionOutcome> {
    // A low/fake TTL is a desync trick aimed at the path to the *final target*.
    // Through a SOCKS5 UDP relay the socket is connected to the trusted relay
    // endpoint, so a low TTL would expire the datagram at/before the relay
    // (dropping it) while achieving no DPI desync. Skip it on the relay path --
    // mirrors execute_udp_fragmented_write_action's relay fallback.
    if ctx.socks_udp_frame {
        return Ok(UdpActionOutcome {
            real_writes_committed: 0,
            payload_bytes_committed: 0,
            technique_action_completed: false,
            ipv6_extension_profile: None,
            fallback_reason: Some(UdpExecutionFallbackReason::RelayPathSkippedPacketMutation),
        });
    }
    set_socket_ttl(ctx, ttl)?;
    Ok(UdpActionOutcome {
        real_writes_committed: 0,
        payload_bytes_committed: 0,
        technique_action_completed: false,
        ipv6_extension_profile: None,
        fallback_reason: None,
    })
}

fn set_socket_ttl(ctx: UdpActionExecContext<'_>, ttl: u8) -> io::Result<()> {
    let socket = socket2::SockRef::from(ctx.upstream);
    match ctx.target {
        SocketAddr::V4(_) => socket.set_ttl_v4(u32::from(ttl)),
        SocketAddr::V6(_) => socket.set_unicast_hops_v6(u32::from(ttl)),
    }
}

fn execute_udp_delay_action(ms: u16) -> io::Result<UdpActionOutcome> {
    thread::sleep(Duration::from_millis(u64::from(ms)));
    Ok(UdpActionOutcome {
        real_writes_committed: 0,
        payload_bytes_committed: 0,
        technique_action_completed: false,
        ipv6_extension_profile: None,
        fallback_reason: None,
    })
}

fn ipv6_extension_profile(
    headers: crate::ip_fragmentation::Ipv6ExtHeaders,
) -> Option<ripdpi_runtime_api::DesyncUdpIpv6ExtensionProfile> {
    use ripdpi_runtime_api::DesyncUdpIpv6ExtensionProfile as Profile;
    if headers.routing || headers.second_frag_next_override.is_some() {
        return Some(Profile::Unknown);
    }
    match (headers.hop_by_hop, headers.dest_opt, headers.dest_opt_fragmentable) {
        (false, false, false) => None,
        (true, false, false) => Some(Profile::HopByHop),
        (true, false, true) => Some(Profile::HopByHop2),
        (false, true, false) => Some(Profile::DestinationOptions),
        (true, true, false) => Some(Profile::HopByHopDestinationOptions),
        _ => Some(Profile::Unknown),
    }
}

fn applied_ipv6_extension_profile(
    target: SocketAddr,
    headers: crate::ip_fragmentation::Ipv6ExtHeaders,
    fallback_reason: Option<UdpExecutionFallbackReason>,
) -> Option<ripdpi_runtime_api::DesyncUdpIpv6ExtensionProfile> {
    if target.is_ipv4() || fallback_reason.is_some() {
        return None;
    }
    ipv6_extension_profile(headers)
}

/// Errors the decoy itself causes: too large (EMSGSIZE), no buffer space
/// (ENOBUFS) or a full send buffer. Any other error, such as a pending ICMP
/// error that the connected socket reports on the next send, belongs to the flow
/// and still aborts the plan. EMSGSIZE can also come from an ICMP
/// fragmentation-needed message; the decoy is then too large for the path, and
/// skipping it is still right.
fn is_decoy_local_send_error(error: &io::Error) -> bool {
    error.kind() == io::ErrorKind::WouldBlock
        || matches!(
            platform::socket::OsError::of(error),
            Some(platform::socket::OsError::MessageTooLong | platform::socket::OsError::NoBufferSpace)
        )
}

fn should_fallback_ipfrag_udp_error(error: &io::Error) -> bool {
    error.kind() == io::ErrorKind::InvalidInput
        && error
            .get_ref()
            .and_then(|source| source.downcast_ref::<platform::raw_packet::IpFragmentSendError>())
            .is_some_and(|phase| phase.source.kind() == io::ErrorKind::InvalidInput && !phase.payload_commit_uncertain)
}

#[cfg(test)]
mod ttl_tests;

#[cfg(test)]
mod tests {
    use std::net::UdpSocket;

    use socket2::SockRef;

    use super::*;

    #[test]
    fn udp_fragment_fallback_requires_confirmed_pre_send_invalid_input() {
        use platform::raw_packet::IpFragmentSendError;

        for kind in [
            io::ErrorKind::InvalidInput,
            io::ErrorKind::Unsupported,
            io::ErrorKind::WouldBlock,
            io::ErrorKind::InvalidData,
            io::ErrorKind::Other,
            io::ErrorKind::PermissionDenied,
            io::ErrorKind::TimedOut,
        ] {
            for uncertain in [false, true] {
                let error = io::Error::new(
                    kind,
                    IpFragmentSendError { source: io::Error::from(kind), payload_commit_uncertain: uncertain },
                );
                assert_eq!(
                    should_fallback_ipfrag_udp_error(&error),
                    kind == io::ErrorKind::InvalidInput && !uncertain,
                    "{kind:?}, uncertain={uncertain}",
                );
            }
        }
        assert!(!should_fallback_ipfrag_udp_error(&io::Error::from(io::ErrorKind::InvalidInput)));
    }

    #[test]
    fn failed_optional_prelude_preserves_the_original_and_default_ttl() {
        for bind in ["127.0.0.1:0", "[::1]:0"] {
            let peer = UdpSocket::bind(bind).expect("bind peer");
            peer.set_read_timeout(Some(Duration::from_millis(200))).expect("peer timeout");
            let sender = UdpSocket::bind(bind).expect("bind sender");
            let target = peer.local_addr().expect("peer address");
            sender.connect(target).expect("connect sender");
            let ctx = UdpActionExecContext {
                upstream: &sender,
                target,
                default_ttl: 64,
                protect_path: None,
                ip_id_mode: None,
                socks_udp_frame: false,
            };
            let actions = [
                DesyncAction::SetTtl(8),
                DesyncAction::Write(vec![0; 65_536]),
                DesyncAction::Write(b"remaining decoy".to_vec()),
                DesyncAction::RestoreDefaultTtl,
                DesyncAction::SetTtl(64),
                DesyncAction::Write(b"original".to_vec()),
            ];
            let outcome = execute_udp_actions(ctx, &actions, b"original").expect("original fallback");
            let mut bytes = [0; 64];
            let count = peer.recv(&mut bytes).expect("receive original");
            assert_eq!(&bytes[..count], b"original");
            assert!(peer.recv(&mut bytes).is_err(), "remaining decoys are skipped");
            assert_eq!(outcome.real_writes_committed, 1);
            assert_eq!(outcome.payload_bytes_committed, 8);
            assert!(outcome.completed_actions < outcome.attempted_actions);
            assert_eq!(outcome.fallback_reason, Some(UdpExecutionFallbackReason::PreludeWriteFailed));
            let socket = SockRef::from(&sender);
            let ttl = if target.is_ipv4() { socket.ttl_v4() } else { socket.unicast_hops_v6() };
            assert_eq!(ttl.expect("read restored TTL"), 64);
        }
    }

    #[test]
    fn failed_original_after_prelude_fallback_remains_an_execution_error() {
        let peer = UdpSocket::bind("127.0.0.1:0").expect("bind peer");
        let sender = UdpSocket::bind("127.0.0.1:0").expect("bind sender");
        sender.connect(peer.local_addr().expect("peer address")).expect("connect sender");
        let original = vec![1; 70_000];
        let actions =
            [DesyncAction::SetTtl(8), DesyncAction::Write(vec![0; 65_536]), DesyncAction::Write(original.clone())];
        let error = execute_udp_actions(loopback_ctx(&sender, false), &actions, &original)
            .expect_err("the original is also too large");
        assert_eq!(error.outcome.real_writes_committed, 0);
        assert_eq!(error.outcome.payload_bytes_committed, 0);
        assert_eq!(error.outcome.fallback_reason, Some(UdpExecutionFallbackReason::PreludeWriteFailed));
        assert_eq!(SockRef::from(&sender).ttl_v4().expect("read restored TTL"), 64);
    }

    #[test]
    fn ipv6_extension_headers_project_to_exact_bounded_profile() {
        use ripdpi_runtime_api::DesyncUdpIpv6ExtensionProfile as Profile;

        assert_eq!(ipv6_extension_profile(crate::ip_fragmentation::Ipv6ExtHeaders::default()), None);
        assert_eq!(
            ipv6_extension_profile(crate::ip_fragmentation::Ipv6ExtHeaders {
                hop_by_hop: true,
                dest_opt: true,
                ..Default::default()
            }),
            Some(Profile::HopByHopDestinationOptions),
        );
        assert_eq!(
            ipv6_extension_profile(crate::ip_fragmentation::Ipv6ExtHeaders { routing: true, ..Default::default() }),
            Some(Profile::Unknown),
        );
    }

    #[test]
    fn ipv6_extension_profile_is_only_evidence_for_successful_ipv6_fragmentation() {
        use ripdpi_runtime_api::DesyncUdpIpv6ExtensionProfile as Profile;

        let headers = crate::ip_fragmentation::Ipv6ExtHeaders { hop_by_hop: true, ..Default::default() };
        assert_eq!(
            applied_ipv6_extension_profile("[2001:db8::1]:443".parse().unwrap(), headers, None),
            Some(Profile::HopByHop),
        );
        assert_eq!(applied_ipv6_extension_profile("192.0.2.1:443".parse().unwrap(), headers, None), None);
        assert_eq!(
            applied_ipv6_extension_profile(
                "[2001:db8::1]:443".parse().unwrap(),
                headers,
                Some(UdpExecutionFallbackReason::IpFragmentationFallback),
            ),
            None,
        );
    }

    #[test]
    fn udp_ttl_action_sets_ipv4_ttl() {
        let socket = UdpSocket::bind("127.0.0.1:0").expect("bind IPv4 UDP socket");
        let ctx = UdpActionExecContext {
            upstream: &socket,
            target: "127.0.0.1:443".parse().expect("IPv4 target"),
            default_ttl: 64,
            protect_path: None,
            ip_id_mode: None,
            socks_udp_frame: false,
        };

        execute_udp_ttl_action(ctx, 17).expect("set IPv4 TTL");

        assert_eq!(SockRef::from(&socket).ttl_v4().expect("read IPv4 TTL"), 17);
    }

    #[test]
    fn socks5_udp_frame_prepends_rfc1928_ipv4_header() {
        let target: SocketAddr = "203.0.113.7:443".parse().expect("IPv4 target");
        let framed = frame_socks5_udp_datagram(target, b"ping");
        assert_eq!(framed, vec![0, 0, 0, 0x01, 203, 0, 113, 7, 0x01, 0xbb, b'p', b'i', b'n', b'g']);
    }

    #[test]
    fn socks5_udp_frame_prepends_rfc1928_ipv6_header() {
        let target: SocketAddr = "[2001:db8::1]:443".parse().expect("IPv6 target");
        let framed = frame_socks5_udp_datagram(target, b"x");
        assert_eq!(framed[..4], [0, 0, 0, 0x04]);
        assert_eq!(framed[20..22], [0x01, 0xbb]);
        assert_eq!(framed[22], b'x');
    }

    #[test]
    fn write_action_through_socks_frame_wraps_payload() {
        let relay = UdpSocket::bind("127.0.0.1:0").expect("bind relay");
        let relay_addr = relay.local_addr().expect("relay addr");
        let sender = UdpSocket::bind("127.0.0.1:0").expect("bind sender");
        sender.connect(relay_addr).expect("connect sender");
        let ctx = UdpActionExecContext {
            upstream: &sender,
            target: "203.0.113.7:443".parse().expect("IPv4 target"),
            default_ttl: 64,
            protect_path: None,
            ip_id_mode: None,
            socks_udp_frame: true,
        };

        execute_udp_write_action(ctx, b"ping", true).expect("framed write");

        let mut buf = [0u8; 64];
        let n = relay.recv(&mut buf).expect("recv framed datagram");
        assert_eq!(&buf[..n], &[0, 0, 0, 0x01, 203, 0, 113, 7, 0x01, 0xbb, b'p', b'i', b'n', b'g']);
    }

    #[test]
    fn relay_path_sends_only_the_real_payload_of_a_fake_plan() {
        let relay = UdpSocket::bind("127.0.0.1:0").expect("bind relay");
        relay.set_read_timeout(Some(Duration::from_millis(200))).expect("relay timeout");
        let sender = UdpSocket::bind("127.0.0.1:0").expect("bind sender");
        sender.connect(relay.local_addr().expect("relay addr")).expect("connect sender");
        let target: SocketAddr = "203.0.113.7:443".parse().expect("IPv4 target");
        let ctx = UdpActionExecContext {
            upstream: &sender,
            target,
            default_ttl: 64,
            protect_path: None,
            ip_id_mode: None,
            socks_udp_frame: true,
        };
        let actions = [
            DesyncAction::SetTtl(1),
            DesyncAction::Write(b"fake".to_vec()),
            DesyncAction::RestoreDefaultTtl,
            DesyncAction::Write(b"real".to_vec()),
        ];

        let outcome = execute_udp_actions(ctx, &actions, b"real").expect("relay plan");

        let mut buf = [0u8; 64];
        let n = relay.recv(&mut buf).expect("real datagram");
        assert_eq!(&buf[..n], frame_socks5_udp_datagram(target, b"real").as_slice());
        assert!(relay.recv(&mut buf).is_err(), "no decoy may reach the relay");
        assert_eq!(outcome.completed_actions, actions.len());
        assert_eq!(outcome.real_writes_committed, 1);
        assert_eq!(outcome.fallback_reason, Some(UdpExecutionFallbackReason::RelayPathSkippedPacketMutation));
    }

    #[test]
    fn udp_ttl_action_sets_ipv6_hop_limit() {
        let Ok(socket) = UdpSocket::bind("[::1]:0") else {
            return;
        };
        let ctx = UdpActionExecContext {
            upstream: &socket,
            target: "[::1]:443".parse().expect("IPv6 target"),
            default_ttl: 64,
            protect_path: None,
            ip_id_mode: None,
            socks_udp_frame: false,
        };

        execute_udp_ttl_action(ctx, 17).expect("set IPv6 hop limit");

        assert_eq!(SockRef::from(&socket).unicast_hops_v6().expect("read IPv6 hop limit"), 17);
    }

    #[test]
    fn udp_ttl_action_skipped_when_routing_through_socks5_relay() {
        let socket = UdpSocket::bind("127.0.0.1:0").expect("bind IPv4 UDP socket");
        // Establish a known baseline, then attempt a low (would-be desync) TTL on
        // the SOCKS5-relay path: it must be left untouched, otherwise the datagram
        // would expire at/before the trusted relay instead of reaching it.
        SockRef::from(&socket).set_ttl_v4(55).expect("set baseline TTL");
        let ctx = UdpActionExecContext {
            upstream: &socket,
            target: "127.0.0.1:443".parse().expect("IPv4 target"),
            default_ttl: 64,
            protect_path: None,
            ip_id_mode: None,
            socks_udp_frame: true,
        };

        execute_udp_ttl_action(ctx, 1).expect("ttl action is a no-op on the relay path");

        assert_eq!(
            SockRef::from(&socket).ttl_v4().expect("read IPv4 TTL"),
            55,
            "TTL must be unchanged when routing through a SOCKS5 UDP relay",
        );
    }

    fn loopback_ctx(upstream: &UdpSocket, socks_udp_frame: bool) -> UdpActionExecContext<'_> {
        UdpActionExecContext {
            upstream,
            target: "127.0.0.1:443".parse().expect("IPv4 target"),
            default_ttl: 64,
            protect_path: None,
            ip_id_mode: None,
            socks_udp_frame,
        }
    }

    #[test]
    fn failed_decoy_write_still_sends_real_and_restores_default_ttl() {
        let peer = UdpSocket::bind("127.0.0.1:0").expect("bind peer");
        peer.set_read_timeout(Some(Duration::from_millis(500))).expect("peer timeout");
        let sender = UdpSocket::bind("127.0.0.1:0").expect("bind sender");
        sender.connect(peer.local_addr().expect("peer addr")).expect("connect sender");
        let actions = [
            DesyncAction::SetTtl(8),
            DesyncAction::Write(vec![0; 70_000]),
            DesyncAction::RestoreDefaultTtl,
            DesyncAction::SetTtl(64),
            DesyncAction::Write(b"real".to_vec()),
        ];

        let outcome = execute_udp_actions(loopback_ctx(&sender, false), &actions, b"real")
            .unwrap_or_else(|error| panic!("failed decoy must not abort the plan: {}", error.source));

        let mut buf = [0u8; 16];
        let n = peer.recv(&mut buf).expect("peer receives the real datagram");
        assert_eq!(&buf[..n], b"real");
        assert!(peer.recv(&mut buf).is_err(), "original arrives once");
        assert_eq!(outcome.real_writes_committed, 1);
        assert_eq!(outcome.fallback_reason, Some(UdpExecutionFallbackReason::PreludeWriteFailed));
        assert_eq!(outcome.technique_actions_completed, 0);
        assert_eq!(SockRef::from(&sender).ttl_v4().expect("read IPv4 TTL"), 64);
    }

    #[test]
    fn failed_real_write_still_returns_error() {
        let peer = UdpSocket::bind("127.0.0.1:0").expect("bind peer");
        let sender = UdpSocket::bind("127.0.0.1:0").expect("bind sender");
        sender.connect(peer.local_addr().expect("peer addr")).expect("connect sender");
        let real = vec![7u8; 70_000];
        let actions = [DesyncAction::Write(b"decoy".to_vec()), DesyncAction::Write(real.clone())];

        let result = execute_udp_actions(loopback_ctx(&sender, false), &actions, &real);

        assert!(result.is_err(), "oversized real write must fail");
    }

    #[test]
    fn pending_icmp_error_on_a_decoy_write_still_aborts_the_plan() {
        let closed = UdpSocket::bind("127.0.0.1:0").expect("bind closed peer");
        let closed_addr = closed.local_addr().expect("closed addr");
        drop(closed);
        let sender = UdpSocket::bind("127.0.0.1:0").expect("bind sender");
        sender.connect(closed_addr).expect("connect sender");
        // The port-unreachable reply to this probe stays pending on the socket.
        let _ = sender.send(b"probe");
        thread::sleep(Duration::from_millis(200));
        let actions = [DesyncAction::Write(b"decoy".to_vec()), DesyncAction::Write(b"real".to_vec())];

        let error = execute_udp_actions(loopback_ctx(&sender, false), &actions, b"real")
            .expect_err("a flow error on the decoy write must abort the plan");

        assert_eq!(error.into_io_error().kind(), io::ErrorKind::ConnectionRefused);
    }

    #[test]
    fn failed_decoy_write_still_sends_real_and_restores_default_ipv6_hop_limit() {
        let Ok(peer) = UdpSocket::bind("[::1]:0") else {
            eprintln!("skipping: IPv6 loopback unavailable");
            return;
        };
        peer.set_read_timeout(Some(Duration::from_millis(500))).expect("peer timeout");
        let sender = UdpSocket::bind("[::1]:0").expect("bind IPv6 sender");
        sender.connect(peer.local_addr().expect("peer addr")).expect("connect sender");
        let actions = [
            DesyncAction::SetTtl(8),
            DesyncAction::Write(vec![0; 70_000]),
            DesyncAction::RestoreDefaultTtl,
            DesyncAction::SetTtl(64),
            DesyncAction::Write(b"real".to_vec()),
        ];
        let ctx =
            UdpActionExecContext { target: "[::1]:443".parse().expect("IPv6 target"), ..loopback_ctx(&sender, false) };

        let outcome = execute_udp_actions(ctx, &actions, b"real")
            .unwrap_or_else(|error| panic!("failed decoy must not abort the plan: {}", error.source));

        let mut buf = [0u8; 16];
        let n = peer.recv(&mut buf).expect("peer receives the real datagram");
        assert_eq!(&buf[..n], b"real");
        assert!(peer.recv(&mut buf).is_err(), "original arrives once");
        assert_eq!(outcome.real_writes_committed, 1);
        assert_eq!(outcome.fallback_reason, Some(UdpExecutionFallbackReason::PreludeWriteFailed));
        assert_eq!(SockRef::from(&sender).unicast_hops_v6().expect("read IPv6 hop limit"), 64);
    }

    #[test]
    fn dpi18_failed_original_write_is_not_suppressed() {
        let peer = UdpSocket::bind("127.0.0.1:0").expect("bind peer");
        let sender = UdpSocket::bind("127.0.0.1:0").expect("bind sender");
        sender.connect(peer.local_addr().expect("peer addr")).expect("connect sender");
        let original = vec![0; 70_000];
        let actions = [DesyncAction::Write(original.clone())];
        let error = execute_udp_actions(loopback_ctx(&sender, false), &actions, &original)
            .expect_err("original send failure stays an error");
        assert_eq!(error.outcome.real_writes_committed, 0);
        assert_eq!(error.outcome.completed_actions, 0);
    }

    #[test]
    fn dpi18_fallback_requires_a_known_ttl_after_ttl_changes() {
        let peer = UdpSocket::bind("127.0.0.1:0").expect("bind peer");
        peer.set_read_timeout(Some(Duration::from_millis(200))).expect("peer timeout");
        let sender = UdpSocket::bind("127.0.0.1:0").expect("bind sender");
        sender.connect(peer.local_addr().expect("peer addr")).expect("connect sender");
        let actions =
            [DesyncAction::SetTtl(8), DesyncAction::Write(vec![0; 70_000]), DesyncAction::Write(b"real".to_vec())];
        let ctx = UdpActionExecContext { default_ttl: 0, ..loopback_ctx(&sender, false) };
        let error = execute_udp_actions(ctx, &actions, b"real").expect_err("cannot restore unknown TTL");
        assert_eq!(error.outcome.real_writes_committed, 0);
        let mut buf = [0; 16];
        assert!(peer.recv(&mut buf).is_err(), "original must not use the fake TTL");
    }

    #[test]
    fn dpi18_failed_fallback_original_keeps_error_and_fallback_evidence() {
        let peer = UdpSocket::bind("127.0.0.1:0").expect("bind peer");
        let sender = UdpSocket::bind("127.0.0.1:0").expect("bind sender");
        sender.connect(peer.local_addr().expect("peer addr")).expect("connect sender");
        let original = vec![0; 70_000];
        let actions = [DesyncAction::Write(original.clone()), DesyncAction::Write(original.clone())];
        let error = execute_udp_actions(loopback_ctx(&sender, false), &actions, &original)
            .expect_err("original send failure stays an error");
        assert_eq!(error.outcome.real_writes_committed, 0);
        assert_eq!(error.outcome.completed_actions, 0);
        assert!(error.outcome.fallback_reason.is_some());
    }

    #[test]
    fn decoy_equal_to_payload_is_not_a_real_write() {
        let peer = UdpSocket::bind("127.0.0.1:0").expect("bind peer");
        peer.set_read_timeout(Some(Duration::from_millis(200))).expect("peer timeout");
        let sender = UdpSocket::bind("127.0.0.1:0").expect("bind sender");
        sender.connect(peer.local_addr().expect("peer addr")).expect("connect sender");
        let actions = [
            DesyncAction::SetTtl(8),
            DesyncAction::Write(b"p".to_vec()),
            DesyncAction::RestoreDefaultTtl,
            DesyncAction::SetTtl(64),
            DesyncAction::Write(b"p".to_vec()),
        ];

        let outcome = execute_udp_actions(loopback_ctx(&sender, false), &actions, b"p").expect("direct plan");

        assert_eq!(outcome.real_writes_committed, 1);
        assert_eq!(outcome.technique_actions_completed, 1);
        let mut buf = [0u8; 8];
        assert!(peer.recv(&mut buf).is_ok() && peer.recv(&mut buf).is_ok(), "both datagrams are sent");
    }

    #[test]
    fn relay_path_skips_decoy_equal_to_payload() {
        let relay = UdpSocket::bind("127.0.0.1:0").expect("bind relay");
        relay.set_read_timeout(Some(Duration::from_millis(200))).expect("relay timeout");
        let sender = UdpSocket::bind("127.0.0.1:0").expect("bind sender");
        sender.connect(relay.local_addr().expect("relay addr")).expect("connect sender");
        let actions = [
            DesyncAction::SetTtl(8),
            DesyncAction::Write(b"p".to_vec()),
            DesyncAction::RestoreDefaultTtl,
            DesyncAction::SetTtl(64),
            DesyncAction::Write(b"p".to_vec()),
        ];

        let outcome = execute_udp_actions(loopback_ctx(&sender, true), &actions, b"p").expect("relay plan");

        let mut buf = [0u8; 64];
        assert!(relay.recv(&mut buf).is_ok(), "one framed datagram arrives");
        assert!(relay.recv(&mut buf).is_err(), "the equal decoy must not reach the relay");
        assert_eq!(outcome.real_writes_committed, 1);
    }
}
