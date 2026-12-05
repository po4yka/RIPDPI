mod handshake_io;
#[cfg(test)]
mod handshake_tests;

use std::io;
use std::net::{IpAddr, SocketAddr, TcpStream, ToSocketAddrs};
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::sync::atomic::{AtomicBool, AtomicU16, AtomicUsize, Ordering};
use std::sync::{Arc, LazyLock, Mutex, mpsc};
use std::time::{Duration, Instant};

use rustls::client::danger::ServerCertVerifier;
use socket2::{Domain, Protocol, SockAddr, Socket, Type};

use ripdpi_failure_classifier::{
    ConnectionConcurrencyAssessment as ClassifierAssessment, ConnectionConcurrencyCell as ClassifierCell,
    ConnectionConcurrencyCellStatus as ClassifierStatus, ConnectionConcurrencyVerdict as ClassifierVerdict,
    classify_connection_concurrency_matrix,
};

use crate::transport::TransportConfig;
use crate::types::{
    ConnectionConcurrencyAssessment, ConnectionConcurrencyCellStatus, ConnectionConcurrencyObservationFact,
    ConnectionConcurrencyVerdict, ObservationKind, ProbeDetail, ProbeObservation, ProbeResult, ScanPathMode,
};

use super::super::super::runtime::{
    ExecutionPlan, ExecutionRuntime, ExecutionStageId, ExecutionStageRunner, RunnerArtifacts, RunnerOutcome,
};

const QUICK_LEVELS: &[u16] = &[1, 4];
const AUDIT_LEVELS: &[u16] = &[1, 2, 4, 8];
const MAX_LAUNCH_SPREAD_MS: u32 = 400;
const CONNECT_TIMEOUT: Duration = Duration::from_secs(5);
const CELL_RESULT_DEADLINE: Duration = Duration::from_secs(6);
const RESOLUTION_POLL_INTERVAL: Duration = Duration::from_millis(50);
const MAX_PENDING_SYSTEM_RESOLUTIONS: usize = 4;
const LOCAL_WORKER_FAILURE_SIGNAL: &str = "local_worker_failure";
const WORKER_RESULT_MISSING_SIGNAL: &str = "worker_result_missing";
/// `bounded_scan_io_timeout` error: the local scan or stage deadline passed, which is not network evidence.
const SCAN_DEADLINE_SIGNAL: &str = "scan_deadline_exceeded";
const SCAN_CANCELLED_SIGNAL: &str = "scan_cancelled";

static SYSTEM_RESOLUTION_LIMITER: LazyLock<Arc<ResolutionLimiter>> =
    LazyLock::new(|| Arc::new(ResolutionLimiter::new(MAX_PENDING_SYSTEM_RESOLUTIONS)));

pub(in crate::engine::runners) struct StrategyConnectionConcurrencyRunner;

impl ExecutionStageRunner for StrategyConnectionConcurrencyRunner {
    fn id(&self) -> ExecutionStageId {
        ExecutionStageId::StrategyConnectionConcurrency
    }

    fn phase(&self) -> &'static str {
        "connection_concurrency"
    }

    fn total_steps(&self, plan: &ExecutionPlan) -> usize {
        if !uses_raw_path(plan) {
            return 0;
        }
        eligible_targets(plan).count() * ripdpi_tls_profiles::AVAILABLE_PROFILES.len() * levels_for(plan).len()
    }

    fn run(
        &self,
        plan: &ExecutionPlan,
        runtime: &mut ExecutionRuntime,
        _tls_verifier: Option<&Arc<dyn ServerCertVerifier>>,
    ) -> RunnerOutcome {
        if !uses_raw_path(plan) {
            return RunnerOutcome::Completed;
        }
        let levels = levels_for(plan);
        let current_profile = current_profile(plan);
        let deadline = runtime.stages.deadline().or_else(|| runtime.scan_deadline());
        let mut cells = Vec::new();
        for (target_index, target) in eligible_targets(plan).enumerate() {
            let metadata = target.concurrency_probe.as_ref().expect("eligibility checked");
            let address = match resolve_target(target, deadline, || {
                runtime.is_cancelled() || runtime.is_past_deadline() || runtime.stages.is_past_deadline()
            }) {
                Ok(address) => address,
                Err(error) => {
                    let interrupted = error.kind() == io::ErrorKind::Interrupted
                        || runtime.is_cancelled()
                        || runtime.is_past_deadline()
                        || runtime.stages.is_past_deadline();
                    for cell in skipped_target_cells(
                        target,
                        metadata.cohort_id.as_str(),
                        levels,
                        format!("target resolution failed: {error}"),
                    ) {
                        let measurement = MatrixMeasurement { interrupted, ..MatrixMeasurement::primary(cell) };
                        record_cell(plan, runtime, &measurement);
                        cells.push(measurement);
                    }
                    if interrupted {
                        finalize_assessment(runtime, cells, &current_profile);
                        return RunnerOutcome::Cancelled;
                    }
                    continue;
                }
            };
            let profiles = rotated_profiles(plan.session_id.as_bytes(), target_index);
            let target_matrix = collect_target_matrix(
                target,
                metadata,
                levels,
                &profiles,
                || runtime.is_cancelled() || runtime.is_past_deadline() || runtime.stages.is_past_deadline(),
                |profile, level| {
                    execute_cell(
                        target,
                        &metadata.cohort_id,
                        address,
                        profile,
                        level,
                        deadline,
                        &plan.session_id,
                        runtime.cancel_token(),
                    )
                },
            );
            for cell in &target_matrix.cells {
                record_cell(plan, runtime, cell);
            }
            cells.extend(target_matrix.cells);
            if target_matrix.cancelled {
                finalize_assessment(runtime, cells, &current_profile);
                return RunnerOutcome::Cancelled;
            }
        }
        finalize_assessment(runtime, cells, &current_profile);
        RunnerOutcome::Completed
    }
}

struct MatrixMeasurement {
    cell: ClassifierCell,
    post_check_for: Option<u16>,
    interrupted: bool,
}

impl MatrixMeasurement {
    fn primary(cell: ClassifierCell) -> Self {
        Self { cell, post_check_for: None, interrupted: false }
    }

    fn counts_as_step(&self) -> bool {
        self.post_check_for.is_none() && !self.interrupted
    }
}

struct TargetMatrixOutcome {
    cells: Vec<MatrixMeasurement>,
    cancelled: bool,
}

fn collect_target_matrix<ShouldStop, Execute>(
    target: &crate::types::DomainTarget,
    metadata: &crate::types::ConcurrencyProbeTargetMetadata,
    levels: &[u16],
    profiles: &[&str],
    mut should_stop: ShouldStop,
    mut execute: Execute,
) -> TargetMatrixOutcome
where
    ShouldStop: FnMut() -> bool,
    Execute: FnMut(&str, u16) -> ClassifierCell,
{
    let mut cells = Vec::new();
    let mut frozen = false;
    for (profile_index, &profile) in profiles.iter().enumerate() {
        let mut baseline_healthy = false;
        for (level_index, &level) in levels.iter().enumerate() {
            if should_stop() {
                skip_remaining_cells(&mut cells, target, metadata, levels, profiles, profile_index, level_index);
                return TargetMatrixOutcome { cells, cancelled: true };
            }
            let mut cell = if frozen {
                skipped_cell(target, &metadata.cohort_id, profile, level, "target frozen by failed post-check")
            } else if level > metadata.max_parallelism {
                skipped_cell(target, &metadata.cohort_id, profile, level, "catalog parallelism limit")
            } else {
                execute(profile, level)
            };
            if level == 1 {
                baseline_healthy = healthy_control(&cell);
            }
            if level == 1 || cell.contaminated || cell.status == ClassifierStatus::Skipped {
                let interrupted = cell.status == ClassifierStatus::Skipped && should_stop();
                cells.push(MatrixMeasurement { interrupted, ..MatrixMeasurement::primary(cell) });
                if interrupted {
                    skip_remaining_cells(
                        &mut cells,
                        target,
                        metadata,
                        levels,
                        profiles,
                        profile_index,
                        level_index + 1,
                    );
                    return TargetMatrixOutcome { cells, cancelled: true };
                }
                continue;
            }

            let stopped_before_post_check = should_stop();
            let mut post_check = if stopped_before_post_check {
                skipped_cell(target, &metadata.cohort_id, profile, 1, "scan cancelled before post-check")
            } else {
                execute(profile, 1)
            };
            if !healthy_control(&post_check) {
                cell.contaminated = true;
                if post_check.status == ClassifierStatus::Skipped {
                    cell.skip_reason = Some("same-profile concurrency-1 post-check unavailable".to_string());
                } else {
                    frozen = true;
                    cell.skip_reason = Some("same-profile concurrency-1 post-check failed".to_string());
                    post_check.contaminated = true;
                    post_check.skip_reason = Some("post-check ran during target freeze".to_string());
                }
            } else if !baseline_healthy {
                cell.contaminated = true;
                cell.skip_reason = Some("same-profile concurrency-1 pre-check was not healthy".to_string());
            }

            // Attach the contingent control before the primary step publishes its checkpoint.
            cells.push(MatrixMeasurement { cell: post_check, post_check_for: Some(level), interrupted: false });
            cells.push(MatrixMeasurement::primary(cell));
            if stopped_before_post_check || should_stop() {
                skip_remaining_cells(&mut cells, target, metadata, levels, profiles, profile_index, level_index + 1);
                return TargetMatrixOutcome { cells, cancelled: true };
            }
        }
    }
    TargetMatrixOutcome { cells, cancelled: false }
}

fn healthy_control(cell: &ClassifierCell) -> bool {
    cell.status == ClassifierStatus::Healthy && !cell.contaminated
}

fn skip_remaining_cells(
    cells: &mut Vec<MatrixMeasurement>,
    target: &crate::types::DomainTarget,
    metadata: &crate::types::ConcurrencyProbeTargetMetadata,
    levels: &[u16],
    profiles: &[&str],
    profile_index: usize,
    level_index: usize,
) {
    for (remaining_profile_index, &remaining_profile) in profiles.iter().enumerate().skip(profile_index) {
        let first_level = if remaining_profile_index == profile_index { level_index } else { 0 };
        cells.extend(levels.iter().skip(first_level).map(|remaining_level| MatrixMeasurement {
            interrupted: true,
            ..MatrixMeasurement::primary(skipped_cell(
                target,
                &metadata.cohort_id,
                remaining_profile,
                *remaining_level,
                "scan cancelled before cell execution",
            ))
        }));
    }
}

fn levels_for(plan: &ExecutionPlan) -> &'static [u16] {
    match plan.request.strategy_probe.as_ref().map(|request| request.suite_id.as_str()) {
        Some("full_matrix_v1") => AUDIT_LEVELS,
        _ => QUICK_LEVELS,
    }
}

fn current_profile(plan: &ExecutionPlan) -> String {
    plan.request
        .strategy_probe
        .as_ref()
        .and_then(|request| request.base_proxy_config_json.as_deref())
        .and_then(|config| ripdpi_proxy_config::parse_proxy_config_json(config).ok())
        .and_then(|payload| {
            if let ripdpi_proxy_config::ProxyConfigPayload::Ui { config, .. } = payload {
                Some(config.fake_packets.tls_fingerprint_profile)
            } else {
                None
            }
        })
        .and_then(|profile| ripdpi_tls_profiles::AVAILABLE_PROFILES.contains(&profile.as_str()).then_some(profile))
        .unwrap_or_else(|| "chrome_stable".to_string())
}

fn uses_raw_path(plan: &ExecutionPlan) -> bool {
    plan.request.path_mode == ScanPathMode::RawPath && matches!(plan.transport, TransportConfig::Direct { .. })
}

fn eligible_targets(plan: &ExecutionPlan) -> impl Iterator<Item = &crate::types::DomainTarget> {
    plan.request.domain_targets.iter().filter(|target| target.concurrency_probe.is_some())
}

fn resolve_target(
    target: &crate::types::DomainTarget,
    deadline: Option<Instant>,
    should_stop: impl FnMut() -> bool,
) -> io::Result<SocketAddr> {
    let port = target.https_port.unwrap_or(443);
    let host = target.connect_ip.as_deref().unwrap_or(target.host.as_str());
    if let Ok(ip) = host.parse::<IpAddr>() {
        return Ok(SocketAddr::new(ip, port));
    }
    resolve_host_with(host.to_string(), port, deadline, should_stop, |host, port| {
        (host.as_str(), port)
            .to_socket_addrs()?
            .next()
            .ok_or_else(|| io::Error::new(io::ErrorKind::NotFound, "no target address"))
    })
}

fn resolve_host_with<F, S>(
    host: String,
    port: u16,
    deadline: Option<Instant>,
    should_stop: S,
    resolver: F,
) -> io::Result<SocketAddr>
where
    F: FnOnce(String, u16) -> io::Result<SocketAddr> + Send + 'static,
    S: FnMut() -> bool,
{
    resolve_host_with_limiter(host, port, deadline, should_stop, resolver, Arc::clone(&SYSTEM_RESOLUTION_LIMITER))
}

fn resolve_host_with_limiter<F, S>(
    host: String,
    port: u16,
    deadline: Option<Instant>,
    mut should_stop: S,
    resolver: F,
    limiter: Arc<ResolutionLimiter>,
) -> io::Result<SocketAddr>
where
    F: FnOnce(String, u16) -> io::Result<SocketAddr> + Send + 'static,
    S: FnMut() -> bool,
{
    let started = Instant::now();
    let resolution_deadline = deadline.unwrap_or(started + CONNECT_TIMEOUT).min(started + CONNECT_TIMEOUT);
    if should_stop() {
        return Err(io::Error::new(io::ErrorKind::Interrupted, "target resolution cancelled"));
    }
    if resolution_deadline <= started {
        return Err(io::Error::new(io::ErrorKind::TimedOut, "target resolution timed out"));
    }
    // The blocking resolver owns its permit until it exits, even if the caller times out.
    let permit = limiter
        .try_acquire()
        .ok_or_else(|| io::Error::new(io::ErrorKind::WouldBlock, "target resolution capacity exhausted"))?;
    let (result_tx, result_rx) = mpsc::sync_channel(1);
    std::thread::Builder::new()
        .name("diagnostics-dns-resolution".to_string())
        .spawn(move || {
            let result = resolver(host, port);
            drop(permit);
            let _ = result_tx.send(result);
        })
        .map_err(|error| io::Error::other(format!("failed to start bounded target resolution: {error}")))?;

    loop {
        if should_stop() {
            return Err(io::Error::new(io::ErrorKind::Interrupted, "target resolution cancelled"));
        }
        let Some(remaining) = resolution_deadline.checked_duration_since(Instant::now()) else {
            return Err(io::Error::new(io::ErrorKind::TimedOut, "target resolution timed out"));
        };
        match result_rx.recv_timeout(remaining.min(RESOLUTION_POLL_INTERVAL)) {
            Ok(result) => return result,
            Err(mpsc::RecvTimeoutError::Timeout) => {}
            Err(mpsc::RecvTimeoutError::Disconnected) => {
                return Err(io::Error::other("target resolution worker stopped without a result"));
            }
        }
    }
}

struct ResolutionLimiter {
    active: AtomicUsize,
    max: usize,
}

impl ResolutionLimiter {
    const fn new(max: usize) -> Self {
        Self { active: AtomicUsize::new(0), max }
    }

    fn try_acquire(self: &Arc<Self>) -> Option<ResolutionPermit> {
        self.active
            .try_update(Ordering::AcqRel, Ordering::Acquire, |active| (active < self.max).then_some(active + 1))
            .ok()
            .map(|_| ResolutionPermit { limiter: Arc::clone(self) })
    }
}

struct ResolutionPermit {
    limiter: Arc<ResolutionLimiter>,
}

impl Drop for ResolutionPermit {
    fn drop(&mut self) {
        self.limiter.active.fetch_sub(1, Ordering::Release);
    }
}

fn rotated_profiles(seed: &[u8], target_index: usize) -> Vec<&'static str> {
    let profiles = ripdpi_tls_profiles::AVAILABLE_PROFILES;
    let offset = (seed.iter().fold(0usize, |value, byte| value.wrapping_add(usize::from(*byte))) + target_index)
        % profiles.len();
    profiles.iter().cycle().skip(offset).take(profiles.len()).copied().collect()
}

fn execute_cell(
    target: &crate::types::DomainTarget,
    cohort_id: &str,
    address: SocketAddr,
    profile: &str,
    parallelism: u16,
    deadline: Option<Instant>,
    diagnostics_session_id: &str,
    cancel: &AtomicBool,
) -> ClassifierCell {
    let cell_deadline = Instant::now() + CELL_RESULT_DEADLINE;
    let deadline = deadline.map_or(cell_deadline, |value| value.min(cell_deadline));
    execute_cell_with(target, cohort_id, address, profile, parallelism, Some(deadline), |host, address, profile| {
        if let Some(reason) = handshake_io::interruption(cancel, deadline) {
            return Err(reason.to_string());
        }
        let timeout =
            ripdpi_diagnostics_contracts::util::bounded_scan_io_timeout(CONNECT_TIMEOUT).map_err(str::to_string)?;
        let host = ripdpi_tls_profiles::normalize_server_name(host).map_err(|error| error.to_string())?;
        let connector = ripdpi_tls_profiles::build_connector(profile, true).map_err(|error| error.to_string())?;
        let stream = protected_tcp_connect(address, timeout, diagnostics_session_id);
        if let Some(reason) = handshake_io::interruption(cancel, deadline) {
            return Err(reason.to_string());
        }
        let io = handshake_io::HandshakeIo::new(stream.map_err(|error| error.to_string())?, cancel, deadline, timeout);
        let result = connector.connect(&host, io).map_err(|error| error.to_string());
        if let Some(reason) = handshake_io::interruption(cancel, deadline) {
            return Err(reason.to_string());
        }
        result
    })
}

fn protected_tcp_connect(
    address: SocketAddr,
    timeout: Duration,
    diagnostics_session_id: &str,
) -> io::Result<TcpStream> {
    let domain = if address.is_ipv4() { Domain::IPV4 } else { Domain::IPV6 };
    let socket = Socket::new(domain, Type::STREAM, Some(Protocol::TCP))?;
    ripdpi_runtime_platform::vpn::protect_diagnostics_socket(&socket, None, diagnostics_session_id)?;
    socket.connect_timeout(&SockAddr::from(address), timeout)?;
    Ok(socket.into())
}

fn execute_cell_with<F, T>(
    target: &crate::types::DomainTarget,
    cohort_id: &str,
    address: SocketAddr,
    profile: &str,
    parallelism: u16,
    deadline: Option<Instant>,
    connect: F,
) -> ClassifierCell
where
    F: Fn(&str, SocketAddr, &str) -> Result<T, String> + Sync,
{
    execute_cell_with_worker_limit(target, cohort_id, address, profile, parallelism, deadline, None, connect)
}

#[allow(clippy::too_many_arguments)]
fn execute_cell_with_worker_limit<F, T>(
    target: &crate::types::DomainTarget,
    cohort_id: &str,
    address: SocketAddr,
    profile: &str,
    parallelism: u16,
    deadline: Option<Instant>,
    worker_limit: Option<usize>,
    connect: F,
) -> ClassifierCell
where
    F: Fn(&str, SocketAddr, &str) -> Result<T, String> + Sync,
{
    let launch_times = Arc::new(Mutex::new(Vec::with_capacity(usize::from(parallelism))));
    let active = Arc::new(AtomicU16::new(0));
    let peak = Arc::new(AtomicU16::new(0));
    let started = Instant::now();
    let (outcomes, spawn_failed): (Vec<Result<(), String>>, bool) = std::thread::scope(|scope| {
        let (outcome_tx, outcome_rx) = mpsc::channel();
        let mut handles = Vec::with_capacity(usize::from(parallelism));
        let mut start_txs = Vec::with_capacity(usize::from(parallelism));
        let mut release_txs = Vec::with_capacity(usize::from(parallelism));
        let mut spawn_failed = false;
        for index in 0..parallelism {
            if worker_limit.is_some_and(|limit| handles.len() >= limit) {
                spawn_failed = true;
                break;
            }
            let launch_times = Arc::clone(&launch_times);
            let active = Arc::clone(&active);
            let peak = Arc::clone(&peak);
            let outcome_tx = outcome_tx.clone();
            let (start_tx, start_rx) = mpsc::sync_channel(1);
            let (release_tx, release_rx) = mpsc::sync_channel(1);
            let connect = &connect;
            let worker = std::thread::Builder::new().name(format!("diagnostics-concurrency-{index}")).spawn_scoped(
                scope,
                move || {
                    ripdpi_diagnostics_contracts::util::with_scan_io_deadline(deadline, || {
                        if start_rx.recv().is_err() {
                            return;
                        }
                        // A timeout cut to the remaining scan time is the local deadline, not a silent drop.
                        let clamped = ripdpi_diagnostics_contracts::util::bounded_scan_io_timeout(CONNECT_TIMEOUT)
                            != Ok(CONNECT_TIMEOUT);
                        launch_times.lock().unwrap_or_else(std::sync::PoisonError::into_inner).push(Instant::now());
                        match catch_unwind(AssertUnwindSafe(|| connect(target.host.as_str(), address, profile))) {
                            Ok(Ok(stream)) => {
                                let now_active = active.fetch_add(1, Ordering::AcqRel) + 1;
                                peak.fetch_max(now_active, Ordering::AcqRel);
                                let _ = outcome_tx.send((usize::from(index), Ok(())));
                                let _ = release_rx.recv_timeout(CELL_RESULT_DEADLINE);
                                drop(stream);
                                active.fetch_sub(1, Ordering::AcqRel);
                            }
                            Ok(Err(error))
                                if error == SCAN_DEADLINE_SIGNAL
                                    || error == SCAN_CANCELLED_SIGNAL
                                    || (clamped && classify_error(&error) == "silent_drop") =>
                            {
                                let _ = outcome_tx.send((
                                    usize::from(index),
                                    Err(if error == SCAN_CANCELLED_SIGNAL {
                                        SCAN_CANCELLED_SIGNAL.to_string()
                                    } else {
                                        SCAN_DEADLINE_SIGNAL.to_string()
                                    }),
                                ));
                            }
                            Ok(Err(error)) => {
                                let signal = classify_error(&error).to_string();
                                let _ = outcome_tx.send((usize::from(index), Err(signal)));
                            }
                            Err(_) => {
                                let _ =
                                    outcome_tx.send((usize::from(index), Err(LOCAL_WORKER_FAILURE_SIGNAL.to_string())));
                            }
                        }
                    });
                },
            );
            match worker {
                Ok(handle) => {
                    handles.push((usize::from(index), handle));
                    start_txs.push(start_tx);
                    release_txs.push(release_tx);
                }
                Err(_) => {
                    spawn_failed = true;
                    break;
                }
            }
        }
        if spawn_failed || handles.len() != usize::from(parallelism) {
            drop(start_txs);
        } else {
            for start in start_txs {
                let _ = start.send(());
            }
        }
        drop(outcome_tx);

        let deadline = Instant::now() + CELL_RESULT_DEADLINE;
        let mut outcomes: Vec<Option<Result<(), String>>> = (0..parallelism).map(|_| None).collect();
        let mut received = 0usize;
        while received < usize::from(parallelism) {
            let Some(remaining) = deadline.checked_duration_since(Instant::now()) else {
                break;
            };
            match outcome_rx.recv_timeout(remaining) {
                Ok((index, outcome)) if outcomes.get(index).is_some_and(Option::is_none) => {
                    outcomes[index] = Some(outcome);
                    received += 1;
                }
                Ok(_) => {}
                Err(mpsc::RecvTimeoutError::Timeout | mpsc::RecvTimeoutError::Disconnected) => break,
            }
        }
        for release in release_txs {
            let _ = release.send(());
        }
        for (index, handle) in handles {
            if handle.join().is_err() {
                outcomes[index] = Some(Err(LOCAL_WORKER_FAILURE_SIGNAL.to_string()));
            }
        }
        // A worker may publish its terminal interruption as the receive window closes.
        for (index, outcome) in outcome_rx.try_iter() {
            if outcomes.get(index).is_some_and(Option::is_none) {
                outcomes[index] = Some(outcome);
            }
        }
        let outcomes = outcomes
            .into_iter()
            .map(|outcome| outcome.unwrap_or_else(|| Err(WORKER_RESULT_MISSING_SIGNAL.to_string())))
            .collect::<Vec<_>>();
        (outcomes, spawn_failed)
    });
    if spawn_failed {
        return skipped_cell(target, cohort_id, profile, parallelism, "local concurrency worker unavailable");
    }
    if outcomes.iter().any(|outcome| matches!(outcome, Err(error) if error == LOCAL_WORKER_FAILURE_SIGNAL)) {
        return skipped_cell(target, cohort_id, profile, parallelism, "local concurrency worker failed");
    }
    if outcomes.iter().any(|outcome| matches!(outcome, Err(error) if error == WORKER_RESULT_MISSING_SIGNAL)) {
        return skipped_cell(target, cohort_id, profile, parallelism, "local concurrency worker did not report");
    }
    if outcomes.iter().any(|outcome| matches!(outcome, Err(error) if error == SCAN_CANCELLED_SIGNAL)) {
        return skipped_cell(target, cohort_id, profile, parallelism, "scan cancelled during cell");
    }
    if outcomes.iter().any(|outcome| matches!(outcome, Err(error) if error == SCAN_DEADLINE_SIGNAL)) {
        return skipped_cell(target, cohort_id, profile, parallelism, "scan deadline reached during cell");
    }
    let times = launch_times.lock().expect("launch times lock");
    let launch_spread_ms =
        times.iter().min().zip(times.iter().max()).map_or(0, |(first, last)| duration_ms(last.duration_since(*first)));
    let success_count = outcomes.iter().filter(|outcome| outcome.is_ok()).count() as u16;
    let failure_count = parallelism.saturating_sub(success_count);
    let mut block_signals = outcomes.into_iter().filter_map(Result::err).collect::<Vec<_>>();
    block_signals.sort();
    block_signals.dedup();
    let status = classify_status(parallelism, success_count, !block_signals.is_empty(), launch_spread_ms);
    ClassifierCell {
        target_cohort: cohort_id.to_string(),
        target_id: target.host.clone(),
        tls_profile_id: profile.to_string(),
        requested_parallelism: parallelism,
        observed_peak_parallelism: peak.load(Ordering::Acquire),
        launch_spread_ms,
        burst_window_ms: duration_ms(started.elapsed()),
        success_count,
        failure_count,
        block_signals,
        status,
        contaminated: launch_spread_ms > MAX_LAUNCH_SPREAD_MS,
        skip_reason: (launch_spread_ms > MAX_LAUNCH_SPREAD_MS).then(|| "launch spread exceeded 400 ms".to_string()),
    }
}

fn duration_ms(duration: Duration) -> u32 {
    u32::try_from(duration.as_millis()).unwrap_or(u32::MAX)
}

fn classify_status(parallelism: u16, successes: u16, has_signal: bool, spread_ms: u32) -> ClassifierStatus {
    if spread_ms > MAX_LAUNCH_SPREAD_MS {
        ClassifierStatus::Contaminated
    } else if successes.saturating_mul(4) >= parallelism.saturating_mul(3) {
        ClassifierStatus::Healthy
    } else if successes.saturating_mul(4) <= parallelism && has_signal {
        ClassifierStatus::Blocked
    } else {
        ClassifierStatus::Mixed
    }
}

fn classify_error(error: &str) -> &'static str {
    let error = error.to_ascii_lowercase();
    if error.contains("timed out") || error.contains("timeout") {
        "silent_drop"
    } else if error.contains("reset") || error.contains("broken pipe") {
        "tcp_reset"
    } else if error.contains("alert") || error.contains("handshake") || error.contains("ssl") {
        "tls_alert"
    } else {
        "unknown"
    }
}

fn skipped_cell(
    target: &crate::types::DomainTarget,
    cohort_id: &str,
    profile: &str,
    parallelism: u16,
    reason: &str,
) -> ClassifierCell {
    ClassifierCell {
        target_cohort: cohort_id.to_string(),
        target_id: target.host.clone(),
        tls_profile_id: profile.to_string(),
        requested_parallelism: parallelism,
        observed_peak_parallelism: 0,
        launch_spread_ms: 0,
        burst_window_ms: 0,
        success_count: 0,
        failure_count: 0,
        block_signals: Vec::new(),
        status: ClassifierStatus::Skipped,
        contaminated: false,
        skip_reason: Some(reason.to_string()),
    }
}

fn skipped_target_cells(
    target: &crate::types::DomainTarget,
    cohort_id: &str,
    levels: &[u16],
    reason: String,
) -> Vec<ClassifierCell> {
    ripdpi_tls_profiles::AVAILABLE_PROFILES
        .iter()
        .flat_map(|profile| levels.iter().map(|level| skipped_cell(target, cohort_id, profile, *level, &reason)))
        .collect()
}

fn record_cell(plan: &ExecutionPlan, runtime: &mut ExecutionRuntime, measurement: &MatrixMeasurement) {
    let cell = &measurement.cell;
    let status = contract_status(cell.status);
    let fact = ConnectionConcurrencyObservationFact {
        cohort_id: cell.target_cohort.clone(),
        tls_profile_id: cell.tls_profile_id.clone(),
        requested_parallelism: cell.requested_parallelism,
        observed_peak_parallelism: cell.observed_peak_parallelism,
        launch_spread_ms: cell.launch_spread_ms,
        burst_window_ms: cell.burst_window_ms,
        successes: cell.success_count,
        failures: cell.failure_count,
        block_signals: cell.block_signals.clone(),
        status,
        contaminated: cell.contaminated,
        skip_reason: cell.skip_reason.clone(),
    };
    let effective_status = if cell.contaminated { ConnectionConcurrencyCellStatus::Contaminated } else { status };
    let outcome = format!("{effective_status:?}").to_ascii_lowercase();
    let observation = ProbeObservation {
        kind: ObservationKind::ConnectionConcurrency,
        target: cell.target_id.clone(),
        dns: None,
        domain: None,
        tcp: None,
        quic: None,
        service: None,
        circumvention: None,
        telegram: None,
        throughput: None,
        strategy: None,
        connection_concurrency: Some(fact),
        evidence: cell.block_signals.clone(),
    };
    let mut result = ProbeResult {
        probe_type: "connection_concurrency".to_string(),
        target: cell.target_id.clone(),
        outcome: outcome.clone(),
        details: vec![
            ProbeDetail { key: "tls_profile_id".to_string(), value: cell.tls_profile_id.clone() },
            ProbeDetail { key: "requested_parallelism".to_string(), value: cell.requested_parallelism.to_string() },
            ProbeDetail {
                key: "observed_peak_parallelism".to_string(),
                value: cell.observed_peak_parallelism.to_string(),
            },
        ],
    };
    let role = match (measurement.post_check_for, cell.requested_parallelism) {
        (Some(level), _) => {
            result.details.push(ProbeDetail { key: "controlled_parallelism".to_string(), value: level.to_string() });
            "post_check"
        }
        (None, 1) => "pre_check",
        (None, _) => "burst",
    };
    result.details.push(ProbeDetail { key: "measurement_role".to_string(), value: role.to_string() });
    if !measurement.counts_as_step() {
        runtime.results.push(result);
        runtime.observations.push(observation);
        return;
    }
    runtime.record_step(
        plan,
        "connection_concurrency",
        format!("Concurrency {} × {}: {outcome}", cell.tls_profile_id, cell.requested_parallelism),
        Some(cell.target_id.clone()),
        Some(outcome),
        None,
        RunnerArtifacts { probe_results: vec![result], observations: vec![observation], events: Vec::new() },
    );
}

fn contract_status(status: ClassifierStatus) -> ConnectionConcurrencyCellStatus {
    match status {
        ClassifierStatus::Healthy => ConnectionConcurrencyCellStatus::Healthy,
        ClassifierStatus::Blocked => ConnectionConcurrencyCellStatus::Blocked,
        ClassifierStatus::Mixed => ConnectionConcurrencyCellStatus::Mixed,
        ClassifierStatus::Contaminated => ConnectionConcurrencyCellStatus::Contaminated,
        ClassifierStatus::Skipped => ConnectionConcurrencyCellStatus::Skipped,
    }
}

fn assess_measurements(measurements: Vec<MatrixMeasurement>, current_profile: &str) -> ClassifierAssessment {
    let planned_cells = u16::try_from(measurements.len()).unwrap_or(u16::MAX);
    let mut clean_post_checks = 0_u16;
    let primary: Vec<_> = measurements
        .into_iter()
        .filter_map(|measurement| {
            if measurement.post_check_for.is_some() {
                if healthy_control(&measurement.cell) {
                    clean_post_checks = clean_post_checks.saturating_add(1);
                }
                // Post-checks validate their own burst; they are not baselines or independent measurements.
                None
            } else {
                Some(measurement.cell)
            }
        })
        .collect();
    let mut assessment = classify_connection_concurrency_matrix(&primary, Some(current_profile));
    assessment.planned_cells = planned_cells;
    assessment.clean_cells = assessment.clean_cells.saturating_add(clean_post_checks);
    assessment
}

fn finalize_assessment(runtime: &mut ExecutionRuntime, cells: Vec<MatrixMeasurement>, current_profile: &str) {
    let mut assessment = assess_measurements(cells, current_profile);
    assessment.warnings.push(
        "The global-platform-control-v1 cohort tests axis M only; it does not establish a domestic-AS condition."
            .to_string(),
    );
    assessment
        .warnings
        .push("Browser-originated TLS in proxy mode may bypass owned-stack fingerprint selection.".to_string());
    runtime.strategy.connection_concurrency_assessment = Some(ConnectionConcurrencyAssessment {
        classifier_version: assessment.classifier_version,
        verdict: match assessment.verdict {
            ClassifierVerdict::NoInteraction => ConnectionConcurrencyVerdict::NoInteraction,
            ClassifierVerdict::FingerprintOnly => ConnectionConcurrencyVerdict::FingerprintOnly,
            ClassifierVerdict::ConcurrencyOnly => ConnectionConcurrencyVerdict::ConcurrencyOnly,
            ClassifierVerdict::ConjunctionSuspected => ConnectionConcurrencyVerdict::ConjunctionSuspected,
            ClassifierVerdict::ConjunctionConfirmed => ConnectionConcurrencyVerdict::ConjunctionConfirmed,
            ClassifierVerdict::Inconclusive => ConnectionConcurrencyVerdict::Inconclusive,
        },
        selected_profile_id: assessment.recommended_tls_profile_id,
        safe_cap: assessment.recommended_max_parallel_handshakes,
        planned_cells: usize::from(assessment.planned_cells),
        clean_cells: usize::from(assessment.clean_cells),
        affected_targets: usize::from(assessment.affected_target_count),
        healthy_caps_by_profile: assessment.healthy_caps_by_profile,
        warnings: assessment.warnings,
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn unrecognised_errors_are_not_reported_as_a_freeze() {
        assert_eq!(classify_error("connection timed out"), "silent_drop");
        assert_eq!(classify_error("Connection reset by peer"), "tcp_reset");
        assert_eq!(classify_error("received fatal alert: HandshakeFailure"), "tls_alert");
        assert_eq!(classify_error("invalid peer certificate: UnknownIssuer"), "unknown");
        assert_eq!(classify_error("no route to host"), "unknown");
    }
    use local_network_fixture::{FixtureConfig, FixtureStack};

    fn target() -> crate::types::DomainTarget {
        crate::types::DomainTarget {
            host: "fixture.test".to_string(),
            connect_ip: Some("127.0.0.1".to_string()),
            connect_ips: Vec::new(),
            https_port: Some(443),
            http_port: None,
            http_path: "/".to_string(),
            is_control: false,
            control_tier: None,
            concurrency_probe: Some(crate::types::ConcurrencyProbeTargetMetadata {
                cohort_id: "fixture".to_string(),
                max_parallelism: 8,
            }),
        }
    }

    #[test]
    fn thresholds_keep_mixed_results_out_of_blocked_cells() {
        assert_eq!(classify_status(4, 3, false, 10), ClassifierStatus::Healthy);
        assert_eq!(classify_status(4, 1, true, 10), ClassifierStatus::Blocked);
        assert_eq!(classify_status(4, 2, true, 10), ClassifierStatus::Mixed);
        assert_eq!(classify_status(4, 4, false, 401), ClassifierStatus::Contaminated);
    }

    #[test]
    fn profile_rotation_distributes_first_profile_by_target() {
        let first = rotated_profiles(b"seed", 0);
        let second = rotated_profiles(b"seed", 1);
        assert_ne!(first[0], second[0]);
        assert_eq!(first.len(), 6);
    }

    #[test]
    fn synthetic_pair_failure_records_real_barrier_peak_and_existing_signal() {
        let cell = execute_cell_with(
            &target(),
            "fixture",
            "127.0.0.1:443".parse().expect("address"),
            "safari_stable",
            4,
            None,
            |_, _, profile| {
                if profile == "safari_stable" { Err("connection reset".to_string()) } else { Ok(()) }
            },
        );
        assert_eq!(cell.status, ClassifierStatus::Blocked);
        assert_eq!(cell.requested_parallelism, 4);
        assert!(cell.launch_spread_ms <= MAX_LAUNCH_SPREAD_MS);
        assert_eq!(cell.block_signals, vec!["tcp_reset"]);
    }

    #[test]
    fn synthetic_successes_are_held_until_observed_peak_reaches_requested_level() {
        let cell = execute_cell_with(
            &target(),
            "fixture",
            "127.0.0.1:443".parse().expect("address"),
            "firefox_stable",
            4,
            None,
            |_, _, _| Ok(()),
        );
        assert_eq!(cell.status, ClassifierStatus::Healthy);
        assert_eq!(cell.observed_peak_parallelism, 4);
    }

    #[test]
    fn panicking_connector_skips_the_cell_without_a_network_block_signal() {
        let calls = AtomicU16::new(0);
        let started = Instant::now();
        let cell = execute_cell_with(
            &target(),
            "fixture",
            "127.0.0.1:443".parse().expect("address"),
            "chrome_stable",
            4,
            None,
            |_, _, _| {
                if calls.fetch_add(1, Ordering::AcqRel) == 0 {
                    panic!("synthetic connector panic");
                }
                Ok(())
            },
        );

        assert!(started.elapsed() < Duration::from_secs(1));
        assert_eq!(cell.status, ClassifierStatus::Skipped);
        assert!(cell.block_signals.is_empty());
        assert_eq!(cell.skip_reason.as_deref(), Some("local concurrency worker failed"));
    }

    #[test]
    fn partial_worker_spawn_failure_releases_already_started_workers() {
        let started = Instant::now();
        let cell = execute_cell_with_worker_limit(
            &target(),
            "fixture",
            "127.0.0.1:443".parse().expect("address"),
            "chrome_stable",
            4,
            None,
            Some(2),
            |_, _, _| Ok(()),
        );

        assert!(started.elapsed() < Duration::from_secs(1));
        assert_eq!(cell.success_count, 0);
        assert_eq!(cell.failure_count, 0);
        assert!(cell.block_signals.is_empty());
        assert_eq!(cell.status, ClassifierStatus::Skipped);
        assert_eq!(cell.skip_reason.as_deref(), Some("local concurrency worker unavailable"));
    }

    #[test]
    fn blocking_system_resolution_is_bounded_by_scan_deadline() {
        let (release_tx, release_rx) = mpsc::channel();
        let started = Instant::now();
        let result = resolve_host_with(
            "blocked.example.test".to_string(),
            443,
            Some(Instant::now() + Duration::from_millis(50)),
            || false,
            move |_, _| {
                let _ = release_rx.recv();
                Ok("127.0.0.1:443".parse().expect("address"))
            },
        );

        assert_eq!(result.expect_err("resolution must time out").kind(), io::ErrorKind::TimedOut);
        assert!(started.elapsed() < Duration::from_secs(1));
        let _ = release_tx.send(());
    }

    #[test]
    fn blocked_system_resolvers_are_capacity_limited() {
        let limiter = Arc::new(ResolutionLimiter::new(1));
        let (started_tx, started_rx) = mpsc::channel();
        let (release_tx, release_rx) = mpsc::channel();
        let first_limiter = Arc::clone(&limiter);
        let first = std::thread::spawn(move || {
            resolve_host_with_limiter(
                "first.example.test".to_string(),
                443,
                Some(Instant::now() + Duration::from_secs(1)),
                || false,
                move |_, _| {
                    started_tx.send(()).expect("signal resolver start");
                    release_rx.recv().expect("release resolver");
                    Ok("127.0.0.1:443".parse().expect("address"))
                },
                first_limiter,
            )
        });
        started_rx.recv_timeout(Duration::from_secs(1)).expect("first resolver started");

        let second = resolve_host_with_limiter(
            "second.example.test".to_string(),
            443,
            Some(Instant::now() + Duration::from_secs(1)),
            || false,
            |_, _| panic!("capacity-rejected resolver must not run"),
            Arc::clone(&limiter),
        );

        assert_eq!(second.expect_err("second resolver must be rejected").kind(), io::ErrorKind::WouldBlock);
        release_tx.send(()).expect("release first resolver");
        assert!(first.join().expect("join first resolver").is_ok());
    }

    #[test]
    fn completed_resolution_frees_capacity_before_next_lookup() {
        let limiter = Arc::new(ResolutionLimiter::new(1));
        let address = "127.0.0.1:443".parse().expect("address");
        for _ in 0..128 {
            let resolved = resolve_host_with_limiter(
                "completed.example.test".to_string(),
                443,
                Some(Instant::now() + Duration::from_secs(1)),
                || false,
                move |_, _| Ok(address),
                Arc::clone(&limiter),
            )
            .expect("next lookup must have capacity immediately");
            assert_eq!(resolved, address);
            assert_eq!(limiter.active.load(Ordering::Acquire), 0, "returned result must release capacity");
        }
    }

    #[test]
    fn timed_out_resolution_keeps_permit_until_worker_exits() {
        let limiter = Arc::new(ResolutionLimiter::new(1));
        let (release_tx, release_rx) = mpsc::channel();
        let timed_out = resolve_host_with_limiter(
            "timed-out.example.test".to_string(),
            443,
            Some(Instant::now() + Duration::from_millis(50)),
            || false,
            move |_, _| {
                let _ = release_rx.recv();
                Ok("127.0.0.1:443".parse().expect("address"))
            },
            Arc::clone(&limiter),
        );

        assert_eq!(timed_out.expect_err("wait must time out").kind(), io::ErrorKind::TimedOut);
        assert_eq!(limiter.active.load(Ordering::Acquire), 1, "blocked worker must retain its permit");

        let follow_up = resolve_host_with_limiter(
            "followup.example.test".to_string(),
            443,
            Some(Instant::now() + Duration::from_millis(100)),
            || false,
            |_, _| panic!("capacity-rejected resolver must not run"),
            Arc::clone(&limiter),
        );
        assert_eq!(follow_up.expect_err("capacity must stay full").kind(), io::ErrorKind::WouldBlock);
        release_tx.send(()).expect("release blocked worker");
        let wait_deadline = Instant::now() + Duration::from_secs(1);
        while limiter.active.load(Ordering::Acquire) != 0 && Instant::now() < wait_deadline {
            std::thread::yield_now();
        }
        assert_eq!(limiter.active.load(Ordering::Acquire), 0, "permit must release after worker exits");
    }

    #[test]
    fn cancelled_resolution_does_not_spawn_a_worker() {
        let resolver_called = Arc::new(std::sync::atomic::AtomicBool::new(false));
        let resolver_called_by_worker = Arc::clone(&resolver_called);

        let result = resolve_host_with_limiter(
            "cancelled.example.test".to_string(),
            443,
            None,
            || true,
            move |_, _| {
                resolver_called_by_worker.store(true, Ordering::Release);
                Ok("127.0.0.1:443".parse().expect("address"))
            },
            Arc::new(ResolutionLimiter::new(1)),
        );

        assert_eq!(result.expect_err("cancelled resolution must stop").kind(), io::ErrorKind::Interrupted);
        assert!(!resolver_called.load(Ordering::Acquire));
    }

    #[test]
    fn local_fixture_accepts_every_canonical_profile_with_real_parallel_streams() {
        let fixture = FixtureStack::start(FixtureConfig {
            tcp_echo_port: 0,
            udp_echo_port: 0,
            tls_echo_port: 0,
            dns_udp_port: 0,
            dns_http_port: 0,
            dns_dot_port: 0,
            dns_dnscrypt_port: 0,
            dns_doq_port: 0,
            dns_odoh_proxy_port: 0,
            dns_odoh_target_port: 0,
            socks5_port: 0,
            control_port: 0,
            ..FixtureConfig::default()
        })
        .expect("start local network fixture");
        let manifest = fixture.manifest();
        let address = SocketAddr::from(([127, 0, 0, 1], manifest.tls_echo_port));
        let target = crate::types::DomainTarget {
            host: manifest.fixture_domain.clone(),
            connect_ip: Some("127.0.0.1".to_string()),
            connect_ips: Vec::new(),
            https_port: Some(manifest.tls_echo_port),
            http_port: None,
            http_path: "/".to_string(),
            is_control: false,
            control_tier: None,
            concurrency_probe: Some(crate::types::ConcurrencyProbeTargetMetadata {
                cohort_id: "fixture".to_string(),
                max_parallelism: 8,
            }),
        };

        for profile in ripdpi_tls_profiles::AVAILABLE_PROFILES {
            let cell = execute_cell_with(&target, "fixture", address, profile, 2, None, |host, address, profile| {
                let connector =
                    ripdpi_tls_profiles::build_connector(profile, false).map_err(|error| error.to_string())?;
                let stream =
                    protected_tcp_connect(address, CONNECT_TIMEOUT, "fixture").map_err(|error| error.to_string())?;
                connector.connect(host, stream).map_err(|error| error.to_string())
            });
            assert_eq!(cell.status, ClassifierStatus::Healthy, "{profile}");
            assert_eq!(cell.observed_peak_parallelism, 2, "{profile}");
        }
    }

    #[test]
    fn failed_same_profile_post_check_freezes_target_and_skips_remaining_profiles() {
        let target = target();
        let metadata = target.concurrency_probe.as_ref().expect("metadata");
        let mut calls = 0;
        let outcome = collect_target_matrix(
            &target,
            metadata,
            QUICK_LEVELS,
            &["chrome_stable", "firefox_stable"],
            || false,
            |profile, level| {
                calls += 1;
                let status = if profile == "chrome_stable" && level == 1 && calls > 2 {
                    ClassifierStatus::Blocked
                } else {
                    ClassifierStatus::Healthy
                };
                test_cell(profile, level, status)
            },
        );

        assert!(!outcome.cancelled);
        assert!(outcome.cells.iter().any(|measurement| measurement.cell.contaminated));
        assert!(outcome.cells.iter().any(|measurement| {
            let cell = &measurement.cell;
            cell.tls_profile_id == "firefox_stable"
                && cell.status == ClassifierStatus::Skipped
                && cell.skip_reason.as_deref() == Some("target frozen by failed post-check")
        }));
    }

    #[test]
    fn cancellation_returns_partial_cells_for_report_recovery() {
        let target = target();
        let metadata = target.concurrency_probe.as_ref().expect("metadata");
        let checks = AtomicU16::new(0);
        let outcome = collect_target_matrix(
            &target,
            metadata,
            QUICK_LEVELS,
            &["chrome_stable", "firefox_stable"],
            || checks.fetch_add(1, Ordering::AcqRel) >= 1,
            |profile, level| test_cell(profile, level, ClassifierStatus::Healthy),
        );

        assert!(outcome.cancelled);
        assert_eq!(outcome.cells.iter().filter(|measurement| healthy_control(&measurement.cell)).count(), 1);
        assert!(outcome.cells.iter().any(|measurement| measurement.cell.status == ClassifierStatus::Skipped));
        assert_eq!(outcome.cells.iter().filter(|row| row.counts_as_step()).count(), 1);
        let assessment = assess_measurements(outcome.cells, "chrome_stable");
        assert_eq!(assessment.verdict, ClassifierVerdict::Inconclusive);
    }

    #[test]
    fn scan_deadline_error_skips_the_cell_without_a_network_block_signal() {
        let cell = execute_cell_with(
            &target(),
            "fixture",
            "127.0.0.1:443".parse().expect("address"),
            "chrome_stable",
            4,
            None,
            |_, _, _| -> Result<(), String> { Err("scan_deadline_exceeded".to_string()) },
        );

        assert_eq!(cell.status, ClassifierStatus::Skipped);
        assert!(cell.block_signals.is_empty());
    }

    #[test]
    fn deadline_after_a_cell_skips_its_post_check_instead_of_freezing_the_target() {
        let target = target();
        let metadata = target.concurrency_probe.as_ref().expect("metadata");
        let level_four_done = std::cell::Cell::new(false);
        let mut post_checks = 0;
        let outcome = collect_target_matrix(
            &target,
            metadata,
            QUICK_LEVELS,
            &["chrome_stable"],
            || level_four_done.get(),
            |profile, level| {
                if level == 4 {
                    level_four_done.set(true);
                } else if level_four_done.get() {
                    post_checks += 1;
                }
                test_cell(profile, level, ClassifierStatus::Healthy)
            },
        );

        assert_eq!(post_checks, 0);
        assert!(outcome.cancelled);
        let burst = outcome.cells.iter().find(|measurement| measurement.cell.requested_parallelism == 4).unwrap();
        assert_eq!(burst.cell.status, ClassifierStatus::Healthy);
        assert!(burst.cell.contaminated);
        assert!(outcome.cells.iter().any(|measurement| {
            measurement.post_check_for == Some(4) && measurement.cell.status == ClassifierStatus::Skipped
        }));
        assert_eq!(outcome.cells.iter().filter(|row| row.counts_as_step()).count(), 2);
    }

    #[test]
    fn timeout_cut_short_by_the_scan_deadline_skips_the_cell() {
        let deadline = Some(Instant::now() + Duration::from_secs(2));
        let timed_out = |_: &str, _: SocketAddr, _: &str| -> Result<(), String> { Err("connection timed out".into()) };
        let address = "127.0.0.1:443".parse().expect("address");
        let cell = execute_cell_with(&target(), "fixture", address, "chrome_stable", 4, deadline, timed_out);
        assert_eq!(cell.status, ClassifierStatus::Skipped);
        assert!(cell.block_signals.is_empty());

        let cell = execute_cell_with(&target(), "fixture", address, "chrome_stable", 4, None, timed_out);
        assert_eq!(cell.status, ClassifierStatus::Blocked, "a full-length timeout is still a silent drop");
        assert_eq!(cell.block_signals, vec!["silent_drop"]);
    }

    #[test]
    fn skipped_post_check_does_not_freeze_the_target() {
        let target = target();
        let metadata = target.concurrency_probe.as_ref().expect("metadata");
        let mut executed = Vec::new();
        let outcome = collect_target_matrix(
            &target,
            metadata,
            QUICK_LEVELS,
            &["chrome_stable", "firefox_stable"],
            || false,
            |profile, level| {
                executed.push((profile.to_string(), level));
                let post_check = level == 1 && executed.iter().filter(|(p, _)| p == profile).count() == 3;
                let status = if post_check { ClassifierStatus::Skipped } else { ClassifierStatus::Healthy };
                test_cell(profile, level, status)
            },
        );

        assert!(!outcome.cancelled);
        assert_eq!(executed.iter().filter(|(profile, _)| profile == "firefox_stable").count(), 3);
        let assessment = assess_measurements(outcome.cells, "chrome_stable");
        assert_eq!(assessment.recommended_max_parallel_handshakes, Some(1));
        assert_eq!(assessment.planned_cells, 6);
        assert_eq!(assessment.clean_cells, 2);
    }

    #[test]
    fn conjunction_requires_the_original_pre_check_and_matching_post_check() {
        use ClassifierStatus::{Blocked, Healthy, Skipped};

        for (pre_check, post_check, expected) in [
            (Healthy, Healthy, ClassifierVerdict::ConjunctionConfirmed),
            (Healthy, Skipped, ClassifierVerdict::Inconclusive),
            (Skipped, Healthy, ClassifierVerdict::Inconclusive),
        ] {
            let mut cells = Vec::new();
            for host in ["fixture-a.test", "fixture-b.test"] {
                let mut target = target();
                target.host = host.to_string();
                let metadata = target.concurrency_probe.as_ref().expect("metadata");
                let mut chrome_control = 0;
                let outcome = collect_target_matrix(
                    &target,
                    metadata,
                    QUICK_LEVELS,
                    &["chrome_stable", "firefox_stable"],
                    || false,
                    |profile, level| {
                        let status = match (profile, level) {
                            ("chrome_stable", 1) => {
                                chrome_control += 1;
                                if chrome_control == 1 { pre_check } else { post_check }
                            }
                            ("chrome_stable", _) => Blocked,
                            _ => Healthy,
                        };
                        let mut cell = test_cell(profile, level, status);
                        cell.target_id = host.to_string();
                        cell
                    },
                );
                cells.extend(outcome.cells);
            }
            let assessment = assess_measurements(cells, "chrome_stable");
            assert_eq!(assessment.verdict, expected, "{pre_check:?}/{post_check:?}");
        }
    }

    fn test_cell(profile: &str, level: u16, status: ClassifierStatus) -> ClassifierCell {
        ClassifierCell {
            target_cohort: "fixture".to_string(),
            target_id: "fixture.test".to_string(),
            tls_profile_id: profile.to_string(),
            requested_parallelism: level,
            observed_peak_parallelism: level,
            launch_spread_ms: 1,
            burst_window_ms: 10,
            success_count: u16::from(status == ClassifierStatus::Healthy) * level,
            failure_count: u16::from(status == ClassifierStatus::Blocked) * level,
            block_signals: (status == ClassifierStatus::Blocked)
                .then(|| "connection_freeze".to_string())
                .into_iter()
                .collect(),
            status,
            contaminated: false,
            skip_reason: None,
        }
    }
}
