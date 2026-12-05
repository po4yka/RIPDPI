use crate::{ConfigError, DesyncGroup, RuntimeConfig, TcpChainStep, TcpChainStepKind};

pub(super) fn add_group(groups: &mut Vec<DesyncGroup>) -> Result<&mut DesyncGroup, ConfigError> {
    if groups.len() >= 64 {
        return Err(ConfigError::invalid("groups", Some("too many groups")));
    }
    groups.push(DesyncGroup::new(groups.len()));
    Ok(groups.last_mut().expect("the push above leaves a last group"))
}

pub(super) fn validate_seqovl_terminal(config: RuntimeConfig) -> Result<RuntimeConfig, ConfigError> {
    for group in &config.groups {
        if let Some(index) = group.actions.tcp_chain.iter().position(|step| step.kind() == TcpChainStepKind::SeqOverlap)
            && group.actions.tcp_chain[index + 1..].iter().any(|step| !step.kind().is_tls_prelude())
        {
            return Err(ConfigError::invalid("--seqovl", Some("seqovl must be the last tcp send step")));
        }
    }
    Ok(config)
}

pub(super) fn unrestricted(group: &DesyncGroup) -> bool {
    group.matches.filters.host_filters_empty()
        && group.matches.proto == 0
        && group.matches.port_filter.is_none()
        && group.matches.detect == 0
        && group.matches.filters.ip_filters_empty()
}

pub(super) fn seqovl_step_mut(group: &mut DesyncGroup) -> Option<&mut TcpChainStep> {
    group.actions.tcp_chain.iter_mut().rev().find(|step| step.kind() == TcpChainStepKind::SeqOverlap)
}
