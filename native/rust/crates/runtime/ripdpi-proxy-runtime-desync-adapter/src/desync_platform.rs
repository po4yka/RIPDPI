mod capability;
mod conversion;
mod fake_tcp;
mod flagged_payload;
mod fragmentation;
mod multi_disorder;
mod ordered_segments;
mod payload_sender;
mod seq_overlap;
mod socket_options;

use std::net::TcpStream;

use ripdpi_proxy_config::ProxyDirectPathCapability;
use ripdpi_session::OutboundProgress;

use crate::sync::AtomicBool;

pub use crate::socket_lua::{PayloadPlan, SocketLuaFlow, SocketLuaStrategies};
pub use ripdpi_desync_runtime::send_payload_segments as send_lua_payload_segments;
pub use ripdpi_runtime_decision_ports::adaptive_ports::{EvolutionAttempt, EvolutionHintContext, FakeTtlAttempt};

pub use ripdpi_desync_runtime::{
    OutboundSendError, OutboundSendOutcome, PcapHook, TcpExecutionDisposition, TcpExecutionReceipt, TcpFallbackReason,
    TcpOffsetMarkerBase, TcpStrategyFamily, TcpTerminalReason, primary_tcp_strategy_family,
};

#[derive(Clone)]
pub struct TcpDesyncExecutor {
    config: ripdpi_config::RuntimeConfig,
}

pub fn tcp_desync_executor(config: &ripdpi_config::RuntimeConfig) -> TcpDesyncExecutor {
    TcpDesyncExecutor { config: config.clone() }
}

pub struct TcpDesyncExecutionContext<'a> {
    pub executor: &'a TcpDesyncExecutor,
    pub runtime_context: Option<&'a ripdpi_proxy_config::ProxyRuntimeContext>,
    pub telemetry: Option<&'a dyn ripdpi_runtime_api::RuntimeTelemetrySink>,
    pub adaptive_hints: &'a dyn ripdpi_runtime_decision_ports::adaptive_ports::AdaptiveHintPort,
    pub adaptive_feedback: &'a dyn ripdpi_runtime_decision_ports::adaptive_ports::AdaptiveFeedbackPort,
    pub ttl_unavailable: &'a AtomicBool,
    pub pcap_hook: Option<&'a PcapHook>,
}

pub struct DesyncSendRequest<'a> {
    pub fake_ttl_attempt: Option<&'a mut Option<FakeTtlAttempt>>,
    pub evolution_attempt: Option<&'a mut Option<EvolutionAttempt>>,
    pub lua_flow: Option<&'a crate::socket_lua::SocketLuaFlow>,
    pub group_index: usize,
    pub group_override: Option<&'a ripdpi_config::DesyncGroup>,
    pub payload: &'a [u8],
    pub progress: OutboundProgress,
    pub host: Option<&'a str>,
    pub target: std::net::SocketAddr,
}

pub struct RuntimeTcpDesyncPlatform;

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct TcpActivationProbe {
    pub has_timestamp: Option<bool>,
    pub window_size: Option<i64>,
    pub mss: Option<i64>,
}

pub fn tcp_segment_hint(stream: &TcpStream) -> Option<ripdpi_packets::TcpSegmentHint> {
    capability::tcp_segment_hint(stream)
}

pub fn tcp_activation_state(stream: &TcpStream) -> Option<TcpActivationProbe> {
    capability::tcp_activation_state(stream)
}

pub fn seqovl_supported() -> bool {
    capability::seqovl_supported()
}

#[allow(clippy::too_many_arguments)]
pub fn send_prepared_with_runtime_platform(
    writer: &mut TcpStream,
    config: &ripdpi_config::RuntimeConfig,
    group: &ripdpi_config::DesyncGroup,
    payload: &[u8],
    progress: OutboundProgress,
    context: ripdpi_desync::ActivationContext,
    resolved_fake_ttl: Option<u8>,
    strategy_family_override: Option<&'static str>,
    ttl_unavailable: &AtomicBool,
    pcap_hook: Option<&PcapHook>,
) -> Result<OutboundSendOutcome, OutboundSendError> {
    ripdpi_desync_runtime::send_prepared_with_group(
        writer,
        &RuntimeTcpDesyncPlatform,
        config,
        group,
        payload,
        progress,
        context,
        resolved_fake_ttl,
        strategy_family_override,
        ttl_unavailable,
        pcap_hook,
    )
}

pub fn apply_tcp_capability_policy<'a>(
    group: &'a ripdpi_config::DesyncGroup,
    capability: Option<&ProxyDirectPathCapability>,
    payload: &[u8],
    progress: ripdpi_session::OutboundProgress,
) -> (std::borrow::Cow<'a, ripdpi_config::DesyncGroup>, Option<&'static str>) {
    ripdpi_desync_runtime::apply_tcp_capability_policy(group, capability, payload, progress)
}

pub fn send_tcp_desync_payload(
    writer: &mut TcpStream,
    context: TcpDesyncExecutionContext<'_>,
    request: DesyncSendRequest<'_>,
) -> Result<OutboundSendOutcome, OutboundSendError> {
    if let Some(flow) = request.lua_flow
        && let Some(plan) = flow.plan(
            writer.local_addr()?,
            request.target,
            "tcp",
            request.payload,
            request.host,
            tcp_segment_hint(writer)
                .and_then(|hint| hint.snd_mss)
                .and_then(|mss| u16::try_from(mss).ok())
                .filter(|mss| *mss > 0),
        )?
    {
        let segments = plan
            .actions
            .into_iter()
            .map(|action| match action {
                ripdpi_strategy_trait::DesyncAction::Write(bytes) => Ok(bytes),
                _ => Err(std::io::Error::new(std::io::ErrorKind::InvalidData, "unsupported Lua socket action")),
            })
            .collect::<Result<Vec<_>, _>>()?;
        if let Some(attempt) = request.evolution_attempt.as_deref().copied().flatten() {
            context.adaptive_feedback.discard_evolver_attempt(attempt);
        }
        return send_lua_payload_segments(writer, &segments, context.pcap_hook);
    }
    let config = &context.executor.config;
    let selected_group = crate::model::config::selected_desync_group(config, request.group_index)
        .ok_or_else(|| std::io::Error::new(std::io::ErrorKind::NotFound, "missing desync group"))?;
    let group = request.group_override.unwrap_or(selected_group);
    let capability = ripdpi_runtime_services::decision_helpers::direct_path_capability_for_route(
        context.runtime_context,
        request.host,
        request.target,
    );
    let (effective_group, strategy_family_override) =
        apply_tcp_capability_policy(group, capability, request.payload, request.progress);
    let effective_group = effective_group.as_ref();
    let scope_key = ripdpi_runtime_services::decision_helpers::network_scope_key(config);
    let bound_fake_ttl = request.fake_ttl_attempt.as_deref().copied().flatten();
    let fake_ttl_attempt = if effective_group.actions.auto_ttl.is_some() {
        if let Some(bound) = bound_fake_ttl {
            Some(bound)
        } else {
            context.adaptive_hints.resolve_fake_ttl(
                scope_key,
                request.group_index,
                request.target,
                request.host,
                effective_group,
            )?
        }
    } else {
        None
    };
    let resolved_fake_ttl = fake_ttl_attempt.map(|attempt| attempt.ttl);
    let bound_evolution_attempt = request.evolution_attempt.as_deref().copied().flatten();
    let resolved = context.adaptive_hints.resolve_tcp_hints_with_evolver(
        config,
        EvolutionHintContext { runtime_context: context.runtime_context, existing_attempt: bound_evolution_attempt },
        request.group_index,
        request.target,
        request.host,
        effective_group,
        request.payload,
    )?;
    let adaptive_hints = resolved.hints;
    let morph_policy = crate::model::proxy_config::morph_policy(context.runtime_context);
    crate::model::proxy_config::emit_morph_hint_applied(
        context.telemetry,
        morph_policy,
        request.target,
        crate::model::proxy_config::tcp_morph_hint_family(morph_policy, request.payload, adaptive_hints),
    );
    let morphed_group = crate::model::proxy_config::apply_tcp_morph_policy_to_group(
        morph_policy,
        effective_group,
        request.payload,
        adaptive_hints,
    );
    let activation = activation_context_from_progress(
        request.progress,
        ripdpi_desync::ActivationTransport::Tcp,
        Some(request.payload),
        tcp_segment_hint(writer),
        tcp_activation_state(writer),
        resolved_fake_ttl,
        adaptive_hints,
    );
    let result = send_prepared_with_runtime_platform(
        writer,
        config,
        &morphed_group,
        request.payload,
        request.progress,
        activation,
        resolved_fake_ttl,
        strategy_family_override,
        context.ttl_unavailable,
        context.pcap_hook,
    );
    if let Some(attempt) = resolved.evolution_attempt {
        // A fresh attempt needs an applied tactic. A bound attempt can retain
        // its original observation through plain continuation writes.
        let attributable = result.as_ref().is_ok_and(|outcome| {
            let receipt = &outcome.execution_receipt;
            request.group_override.is_none()
                && strategy_family_override.is_none()
                && (receipt.disposition == TcpExecutionDisposition::Applied
                    || (bound_evolution_attempt.is_some()
                        && receipt.disposition == TcpExecutionDisposition::ActivationSkipped))
                && receipt.payload_bytes_committed > 0
                && receipt.real_writes_committed > 0
                && receipt.fallback_reason.is_none()
        });
        if !attributable || request.evolution_attempt.is_none() {
            context.adaptive_feedback.discard_evolver_attempt(attempt);
        }
        // Keep a dead identity too: a late response must never credit a replacement attempt.
        if let Some(slot) = request.evolution_attempt {
            *slot = Some(attempt);
        }
    }
    let used_ttl = match &result {
        Ok(outcome) => outcome.execution_receipt.adaptive_fake_ttl,
        Err(error) => error.execution_receipt().and_then(|receipt| receipt.adaptive_fake_ttl),
    };
    if let Some(attempt) = fake_ttl_attempt
        && used_ttl == Some(attempt.ttl)
        && let Some(slot) = request.fake_ttl_attempt
    {
        *slot = Some(attempt);
    }
    result
}

pub fn activation_context_from_progress(
    progress: OutboundProgress,
    transport: ripdpi_desync::ActivationTransport,
    payload: Option<&[u8]>,
    tcp_segment_hint: Option<ripdpi_packets::TcpSegmentHint>,
    tcp_activation_state: Option<TcpActivationProbe>,
    resolved_fake_ttl: Option<u8>,
    adaptive: ripdpi_desync::AdaptivePlannerHints,
) -> ripdpi_desync::ActivationContext {
    let has_ech = payload.is_some_and(crate::protocol_payload::payload_has_ech);
    let tcp_state = tcp_activation_state.map_or(
        ripdpi_desync::ActivationTcpState { has_ech: Some(has_ech), ..ripdpi_desync::ActivationTcpState::default() },
        |state| ripdpi_desync::ActivationTcpState {
            has_timestamp: state.has_timestamp,
            has_ech: Some(has_ech),
            window_size: state.window_size,
            mss: state.mss.or_else(|| tcp_segment_hint.and_then(|hint| hint.snd_mss.or(hint.advmss))),
        },
    );
    ripdpi_desync::ActivationContext {
        round: progress.round as i64,
        payload_size: progress.payload_size as i64,
        stream_start: progress.stream_start as i64,
        stream_end: progress.stream_end as i64,
        seqovl_supported: seqovl_supported(),
        transport,
        tcp_segment_hint,
        tcp_state,
        resolved_fake_ttl,
        adaptive,
    }
}
