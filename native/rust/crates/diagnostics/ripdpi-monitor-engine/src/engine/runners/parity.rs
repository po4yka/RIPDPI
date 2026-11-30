use std::sync::atomic::AtomicBool;

use super::connectivity::{
    CircumventionRunner, DnsRunner, EnvironmentRunner, QuicRunner, ServiceRunner, TcpRunner, TelegramRunner,
    ThroughputRunner, WebRunner,
};
use crate::engine::runtime::{CollectedStageOutcome, ExecutionPlan, ExecutionStageRunner};

pub(in crate::engine) type RunnerParityRun = (&'static str, &'static str, usize, CollectedStageOutcome);

/// Run all connectivity runners against a deterministic no-network fixture plan.
pub(in crate::engine) fn connectivity_runner_parity_snapshot(plan: &ExecutionPlan) -> Vec<RunnerParityRun> {
    let cancel = AtomicBool::new(false);
    runners()
        .into_iter()
        .map(|(stage_id, runner)| {
            let total_steps = runner.total_steps(plan);
            let outcome = runner.run_collecting(plan, &cancel, None);
            (stage_id, runner.phase(), total_steps, outcome)
        })
        .collect()
}

fn runners() -> Vec<(&'static str, &'static dyn ExecutionStageRunner)> {
    vec![
        ("Environment", &EnvironmentRunner),
        ("Dns", &DnsRunner),
        ("Web", &WebRunner),
        ("Quic", &QuicRunner),
        ("Tcp", &TcpRunner),
        ("Service", &ServiceRunner),
        ("Circumvention", &CircumventionRunner),
        ("Telegram", &TelegramRunner),
        ("Throughput", &ThroughputRunner),
    ]
}
