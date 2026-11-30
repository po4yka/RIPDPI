use ripdpi_proxy_config::{ProxyConfigPayload, parse_proxy_config_json};

use crate::candidates::build_strategy_probe_suite;
use crate::types::ScanRequest;
use crate::util::probe_session_seed;

use super::runners::STRATEGY_REPORT_BUILDERS;
use super::runtime::StrategyExecutionPlan;

pub(super) fn build_strategy_execution_plan(
    session_id: &str,
    request: &ScanRequest,
) -> Result<StrategyExecutionPlan, String> {
    let sp = request.strategy_probe.clone().ok_or_else(|| "missing strategyProbe settings".to_string())?;
    let json = sp
        .base_proxy_config_json
        .as_deref()
        .filter(|v| !v.trim().is_empty())
        .ok_or_else(|| "strategy_probe scan requires baseProxyConfigJson".to_string())?;
    let (cfg, runtime_context) = match parse_proxy_config_json(json).map_err(|e| e.to_string())? {
        ProxyConfigPayload::Ui { config, runtime_context, .. } => (config, runtime_context),
        ProxyConfigPayload::CommandLine { .. } => {
            return Err("strategy_probe scans only support UI proxy config".into());
        }
    };
    let suite = build_strategy_probe_suite(&sp.suite_id, &cfg)?;
    let probe_seed = probe_session_seed(cfg.host_autolearn.network_scope_key.as_deref(), session_id);
    let (max_candidates, suite_id) = (sp.max_candidates, sp.suite_id);
    Ok(StrategyExecutionPlan {
        suite_id,
        base_config: cfg,
        probe_seed,
        runtime_context,
        suite,
        max_candidates,
        reports: STRATEGY_REPORT_BUILDERS,
    })
}
