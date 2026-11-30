use super::emitter::{
    candidate_approximate_fallback_family, candidate_emitter_tier, candidate_requires_external_emitter,
};
use super::types::{CandidateEligibility, CandidateWarmup, StrategyCandidateSpec};
use ripdpi_config::UdpChainStepKind;
use ripdpi_proxy_config::{ProxyUiConfig, ProxyUiTcpChainStep, parse_udp_chain_step_kind};
use ripdpi_runtime_platform::capability::RuntimeCapability;

pub fn candidate_spec(
    id: &'static str,
    label: &'static str,
    family: &'static str,
    config: ProxyUiConfig,
) -> StrategyCandidateSpec {
    candidate_spec_with_notes_and_eligibility(id, label, family, CandidateEligibility::Always, config, Vec::new())
}

pub fn candidate_spec_with_notes(
    id: &'static str,
    label: &'static str,
    family: &'static str,
    config: ProxyUiConfig,
    notes: Vec<&'static str>,
) -> StrategyCandidateSpec {
    candidate_spec_with_notes_and_eligibility(id, label, family, CandidateEligibility::Always, config, notes)
}

pub fn candidate_spec_with_notes_and_eligibility(
    id: &'static str,
    label: &'static str,
    family: &'static str,
    eligibility: CandidateEligibility,
    config: ProxyUiConfig,
    notes: Vec<&'static str>,
) -> StrategyCandidateSpec {
    let requires_fake_ttl = config_requires_fake_ttl(&config);
    let requires_tcp_fast_open = config.listen.tcp_fast_open;
    let requires_capabilities = config_requires_capabilities(&config);
    StrategyCandidateSpec {
        id,
        label,
        family,
        emitter_tier: candidate_emitter_tier(id, &config),
        requires_external_emitter: candidate_requires_external_emitter(id),
        approximate_fallback_family: candidate_approximate_fallback_family(id),
        quic_layout_family: None,
        eligibility,
        config,
        notes,
        preserve_adaptive_fake_ttl: false,
        active_snapshot_faithful: true,
        warmup: CandidateWarmup::None,
        requires_fake_ttl,
        requires_tcp_fast_open,
        requires_capabilities,
    }
}

pub(super) fn with_quic_layout_family(
    mut spec: StrategyCandidateSpec,
    quic_layout_family: &'static str,
) -> StrategyCandidateSpec {
    spec.quic_layout_family = Some(quic_layout_family);
    spec
}

/// Returns `true` when the config contains at least one TCP step that relies on
/// TTL manipulation to suppress the fake packet at the DPI device. Steps in
/// this set send a segment with a short TTL that expires before it reaches the
/// target server, so it is essential that `setsockopt(IP_TTL)` succeeds.
pub(super) fn config_requires_fake_ttl(config: &ProxyUiConfig) -> bool {
    let step_requires_fake_ttl = |step: &ProxyUiTcpChainStep| {
        matches!(step.kind.as_str(), "fake" | "fakedsplit" | "fakeddisorder" | "hostfake" | "disorder" | "disoob")
    };
    config.chains.tcp_steps.iter().any(step_requires_fake_ttl)
        || config.chains.tcp_rotation.as_ref().is_some_and(|rotation| {
            rotation.candidates.iter().flat_map(|candidate| candidate.tcp_steps.iter()).any(step_requires_fake_ttl)
        })
}

/// Maps a candidate config to the set of [`RuntimeCapability`] entries that
/// must be available for the candidate to emit packets as designed.
///
/// Step-kind → capability mapping:
/// - `fake`, `fakedsplit`, `fakeddisorder`, `hostfake`, `disorder`, `disoob`
///   → [`RuntimeCapability::TtlWrite`] (TTL manipulation to expire fakes before target).
/// - `hostfake` → [`RuntimeCapability::RawTcpFakeSend`] and [`RuntimeCapability::ReplacementSocket`] (raw ordered-segment sender;
///   without it the step is a plain split with no decoys).
/// - `fakerst` → [`RuntimeCapability::RawTcpFakeSend`] (raw-socket fake RST path).
/// - `seqovl` → [`RuntimeCapability::ReplacementSocket`] (TCP_REPAIR replacement socket path).
/// - `ipfrag2_udp` → [`RuntimeCapability::RawUdpFragmentation`] (raw IP UDP fragmentation path).
/// - `multidisorder` → [`RuntimeCapability::RootHelperAvailable`] (TCP_REPAIR / root).
///
pub(super) fn config_requires_capabilities(config: &ProxyUiConfig) -> Vec<RuntimeCapability> {
    let all_steps = config.chains.tcp_steps.iter().chain(
        config
            .chains
            .tcp_rotation
            .as_ref()
            .into_iter()
            .flat_map(|r| r.candidates.iter())
            .flat_map(|c| c.tcp_steps.iter()),
    );

    let mut needs_ttl = false;
    let mut needs_raw_tcp = false;
    let mut needs_raw_udp = false;
    let mut needs_replacement_socket = false;
    #[cfg(feature = "privileged-packets")]
    let mut needs_root = false;

    for step in all_steps {
        match step.kind.as_str() {
            "fake" | "fakedsplit" | "fakeddisorder" | "disorder" | "disoob" => {
                needs_ttl = true;
            }
            "hostfake" => {
                needs_ttl = true;
                needs_raw_tcp = true;
                needs_replacement_socket = true;
            }
            "fakerst" => {
                needs_raw_tcp = true;
            }
            "seqovl" => {
                needs_replacement_socket = true;
            }
            #[cfg(feature = "privileged-packets")]
            "multidisorder" => {
                needs_root = true;
            }
            _ => {}
        }
    }

    for step in &config.chains.udp_steps {
        if matches!(parse_udp_chain_step_kind(&step.kind), Ok(UdpChainStepKind::IpFrag2Udp)) || step.kind == "ipfrag2" {
            needs_raw_udp = true;
        }
    }

    let mut required = Vec::new();
    if needs_ttl {
        required.push(RuntimeCapability::TtlWrite);
    }
    if needs_raw_tcp {
        required.push(RuntimeCapability::RawTcpFakeSend);
    }
    if needs_raw_udp {
        required.push(RuntimeCapability::RawUdpFragmentation);
    }
    if needs_replacement_socket {
        required.push(RuntimeCapability::ReplacementSocket);
    }
    #[cfg(feature = "privileged-packets")]
    if needs_root {
        required.push(RuntimeCapability::RootHelperAvailable);
    }
    required
}

/// Filters `candidates` to those whose required capabilities are all available
/// according to `lookup`.
///
/// `lookup` receives a [`RuntimeCapability`] and returns `true` when that
/// capability is confirmed available. Candidates with an empty
/// `requires_capabilities` slice always pass through.
///
/// This function is intentionally a pure filter: it does not perform its own
/// platform probes and does not consult any global cache. The caller supplies
/// the lookup so that real execution (slice 2.4) and tests can each provide the
/// appropriate source.
#[cfg(test)]
pub fn enumerate_capable_candidates(
    candidates: Vec<StrategyCandidateSpec>,
    lookup: &dyn Fn(RuntimeCapability) -> bool,
) -> Vec<StrategyCandidateSpec> {
    candidates.into_iter().filter(|c| c.requires_capabilities.iter().all(|&cap| lookup(cap))).collect()
}
