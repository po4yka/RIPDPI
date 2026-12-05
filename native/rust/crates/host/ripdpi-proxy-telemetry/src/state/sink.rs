use std::net::{IpAddr, SocketAddr};
use std::sync::atomic::Ordering;

use ripdpi_failure_classifier::{ClassifiedFailure, FailureClass};
use ripdpi_runtime_api::{ListenerAddress, RuntimeTelemetryEvent, RuntimeTelemetrySink};

use super::ProxyTelemetryState;
use crate::types::DirectPathLearningSignal;
use crate::util::now_ms;

impl RuntimeTelemetrySink for ProxyTelemetryState {
    fn on_event(&self, event: RuntimeTelemetryEvent<'_>) {
        match event {
            RuntimeTelemetryEvent::ListenerStarted { bind_addr, max_clients, group_count } => {
                self.on_listener_started(bind_addr, max_clients, group_count);
            }
            RuntimeTelemetryEvent::ListenerStopped => self.on_listener_stopped(),
            RuntimeTelemetryEvent::ClientAccepted => self.on_client_accepted(),
            RuntimeTelemetryEvent::ClientFinished => self.on_client_finished(),
            RuntimeTelemetryEvent::ClientError(error) => self.on_client_error(error),
            RuntimeTelemetryEvent::ClientSlotExhausted => self.on_client_slot_exhausted(),
            RuntimeTelemetryEvent::RouteSelected { target, group_index, host, phase } => {
                self.on_route_selected(target, group_index, host, phase);
            }
            RuntimeTelemetryEvent::FailureClassified { target, failure, host } => {
                self.on_failure_classified(target, failure, host);
            }
            RuntimeTelemetryEvent::UpstreamConnected { upstream_addr, rtt_ms } => {
                self.on_upstream_connected(upstream_addr, rtt_ms);
            }
            RuntimeTelemetryEvent::UpstreamConnectFailed { .. } => {
                // Ordering: Relaxed -- cumulative evidence counter, no happens-before required.
                self.upstream_open_failures.fetch_add(1, Ordering::Relaxed);
            }
            RuntimeTelemetryEvent::UpstreamSocketCreated => {
                // Ordering: Relaxed -- cumulative evidence counter, no happens-before required.
                self.upstream_socket_created.fetch_add(1, Ordering::Relaxed);
            }
            RuntimeTelemetryEvent::UpstreamProtectAttempted => {
                // Ordering: Relaxed -- cumulative evidence counter, no happens-before required.
                self.protect_attempted.fetch_add(1, Ordering::Relaxed);
            }
            RuntimeTelemetryEvent::UpstreamProtectSucceeded => {
                // Ordering: Relaxed -- cumulative evidence counter, no happens-before required.
                self.protect_succeeded.fetch_add(1, Ordering::Relaxed);
            }
            RuntimeTelemetryEvent::UpstreamProtectRejected => {
                // Ordering: Relaxed -- cumulative evidence counter, no happens-before required.
                self.protect_rejected.fetch_add(1, Ordering::Relaxed);
            }
            RuntimeTelemetryEvent::UpstreamProtectError => {
                // Ordering: Relaxed -- cumulative evidence counter, no happens-before required.
                self.protect_errors.fetch_add(1, Ordering::Relaxed);
            }
            RuntimeTelemetryEvent::UpstreamApplicationBytesForwarded { bytes, epoch_ms } => {
                self.record_upstream_application_forward(bytes, epoch_ms);
            }
            RuntimeTelemetryEvent::ApplicationTraffic { sent, received } => {
                // Ordering: Relaxed -- cumulative display counters, no happens-before required.
                self.application_bytes_sent.fetch_add(sent, Ordering::Relaxed);
                self.application_bytes_received.fetch_add(received, Ordering::Relaxed);
            }
            RuntimeTelemetryEvent::TlsHandshakeCompleted { latency_ms, .. } => {
                self.tls_handshake_histogram.record(latency_ms);
            }
            RuntimeTelemetryEvent::RouteAdvanced { target, from_group, to_group, trigger, host } => {
                self.on_route_advanced(target, from_group, to_group, trigger, host);
            }
            RuntimeTelemetryEvent::AdaptiveOverride {
                target,
                group_index,
                trigger_mask,
                failure_class,
                host,
                reason,
            } => {
                self.on_adaptive_override(target, group_index, trigger_mask, failure_class, host, reason);
            }
            RuntimeTelemetryEvent::RetryPaced { target, group_index, reason, backoff_ms } => {
                self.on_retry_paced(target, group_index, reason, backoff_ms);
            }
            RuntimeTelemetryEvent::MorphHintApplied { target, policy_id, family } => {
                self.on_morph_hint_applied(target, policy_id, family);
            }
            RuntimeTelemetryEvent::MorphRollback { target, policy_id, reason } => {
                self.on_morph_rollback(target, policy_id, reason);
            }
            RuntimeTelemetryEvent::HostAutolearnState {
                enabled,
                learned_host_count,
                penalized_host_count,
                blocked_host_count,
                last_block_signal,
                last_block_provider,
            } => self.on_host_autolearn_state(
                enabled,
                learned_host_count,
                penalized_host_count,
                blocked_host_count,
                last_block_signal,
                last_block_provider,
            ),
            RuntimeTelemetryEvent::HostAutolearnEvent { action, host, group_index } => {
                self.on_host_autolearn_event(action, host, group_index);
            }
            RuntimeTelemetryEvent::TelegramDcDetected { target, dc } => self.on_telegram_dc_detected(target, dc),
            RuntimeTelemetryEvent::WsTunnelEscalation { target, dc, success } => {
                self.on_ws_tunnel_escalation(target, dc, success);
            }
            RuntimeTelemetryEvent::WsTunnelFakeSniActive { target, dc } => {
                self.on_ws_tunnel_fake_sni_active(target, dc);
            }
            RuntimeTelemetryEvent::QuicMigrationStatus { target, status, reason } => {
                self.on_quic_migration_status(target, status, reason);
            }
            RuntimeTelemetryEvent::DirectPathLearningSignal {
                authority,
                ip_set_digest,
                event,
                strategy_family,
                app_scope,
            } => self.on_direct_path_learning_signal(authority, ip_set_digest, event, strategy_family, app_scope),
            _ => {}
        }
    }
}

impl ProxyTelemetryState {
    fn on_listener_started(&self, bind_addr: ListenerAddress, max_clients: usize, group_count: usize) {
        let bind_addr = bind_addr.to_string();
        self.update_strings(|s| {
            s.listener_address = Some(bind_addr.clone());
            s.adaptive_trigger_mask = None;
            s.adaptive_last_trigger = None;
            s.adaptive_override_reason = None;
            s.morph_hint_family = None;
            s.morph_rollback_reason = None;
        });
        // Ordering: Release -- pairs with Acquire in snapshot(); publishes listener metadata before readiness.
        self.running.store(true, Ordering::Release);
        // Ordering: Release -- pairs with Acquire load in snapshot(); signals override cleared.
        self.adaptive_override_active.store(false, Ordering::Release);
        let message = format!("listener started addr={bind_addr} maxClients={max_clients} groups={group_count}");
        self.emit_event("proxy", "info", &message, Some("runtime_ready"));
        self.notify_ready();
    }

    fn on_listener_stopped(&self) {
        // Ordering: Release -- pairs with Acquire load in snapshot(); publishes stopped state.
        self.running.store(false, Ordering::Release);
        // Ordering: Release -- readers that Acquire-load running=false also see active_sessions=0.
        self.active_sessions.store(0, Ordering::Release);
        // Ordering: Release -- pairs with Acquire load in snapshot(); signals override cleared.
        self.adaptive_override_active.store(false, Ordering::Release);
        let message = "listener stopped".to_string();
        self.emit_event("proxy", "info", &message, Some("runtime_stopped"));
    }

    fn on_client_accepted(&self) {
        // Ordering: AcqRel -- active_sessions gates display logic; the increment is visible to snapshot readers.
        self.active_sessions.fetch_add(1, Ordering::AcqRel);
        // Ordering: Relaxed -- monotonic counter read for display only; no happens-before needed.
        self.total_sessions.fetch_add(1, Ordering::Relaxed);
    }

    fn on_client_finished(&self) {
        // Ordering: AcqRel/Acquire -- the decrement is visible to concurrent snapshot readers.
        self.active_sessions
            .try_update(Ordering::AcqRel, Ordering::Acquire, |value| Some(value.saturating_sub(1)))
            .ok();
    }

    fn on_client_error(&self, error: &std::io::Error) {
        // Ordering: Relaxed -- counter read for display only, no happens-before needed.
        self.total_errors.fetch_add(1, Ordering::Relaxed);
        if is_transient_network_error(error) {
            // Ordering: Relaxed -- counter read for display only, no happens-before needed.
            self.network_errors.fetch_add(1, Ordering::Relaxed);
        }
        let error_str = error.to_string();
        let message = format!("client error: {error_str}");
        self.emit_redacted_event(
            "proxy",
            "warn",
            &message,
            &format!("client error kind={:?} errno={:?}", error.kind(), error.raw_os_error()),
        );
        self.update_strings(|s| s.last_error = Some(error_str.clone()));
    }

    fn on_route_selected(&self, target: SocketAddr, group_index: usize, host: Option<&str>, phase: &'static str) {
        let target = target.to_string();
        let host = host.map(ToOwned::to_owned);
        // Ordering: Relaxed -- display-only field; readers tolerate stale group index.
        self.last_route_group.store(group_index.try_into().unwrap_or(i64::MAX), Ordering::Relaxed);
        let message = format!(
            "route selected phase={} group={} target={} host={}",
            phase,
            group_index,
            target,
            host.as_deref().unwrap_or("<none>")
        );
        self.emit_redacted_event(
            "proxy",
            "info",
            &message,
            &format!("route selected phase={phase} group={group_index}"),
        );
        self.update_strings(|s| {
            s.last_target = Some(target.clone());
            s.last_host = host.clone();
        });
    }

    fn on_failure_classified(&self, target: SocketAddr, failure: &ClassifiedFailure, host: Option<&str>) {
        let host = host.map(ToOwned::to_owned);
        // Ordering: Relaxed -- counter read for display only, no happens-before needed.
        self.total_errors.fetch_add(1, Ordering::Relaxed);
        if failure.action.as_str() == "retry_with_matching_group" {
            // Ordering: Relaxed -- counter read for display only, no happens-before needed.
            self.network_errors.fetch_add(1, Ordering::Relaxed);
        }
        if is_internet_target(target.ip()) {
            self.count_failure_family(failure.class);
        }
        let target = target.to_string();
        let level = if failure.action.as_str() == "retry_with_matching_group" { "warn" } else { "info" };
        let message = format!(
            "failure classified target={} class={} stage={} action={} host={} evidence={}",
            target,
            failure.class.as_str(),
            failure.stage.as_str(),
            failure.action.as_str(),
            host.as_deref().unwrap_or("<none>"),
            failure.evidence.summary
        );
        self.emit_redacted_event(
            "proxy",
            level,
            &message,
            &format!(
                "failure classified class={} stage={} action={}",
                failure.class.as_str(),
                failure.stage.as_str(),
                failure.action.as_str()
            ),
        );
        {
            let evidence = failure.evidence.summary.clone();
            let class = failure.class.as_str().to_string();
            let action = failure.action.as_str().to_string();
            self.update_strings(|s| {
                s.last_target = Some(target.clone());
                s.last_host = host.clone();
                s.last_error = Some(evidence.clone());
                s.last_failure_class = Some(class.clone());
                s.last_fallback_action = Some(action.clone());
            });
        }
    }

    fn on_client_slot_exhausted(&self) {
        // Ordering: Relaxed -- counter read for display only, no happens-before needed.
        self.slot_exhaustions.fetch_add(1, Ordering::Relaxed);
        self.push_event("proxy", "warn", "client rejected: at capacity".to_string());
    }

    fn on_upstream_connected(&self, upstream_addr: SocketAddr, rtt_ms: Option<u64>) {
        let upstream_address = upstream_addr.to_string();
        // Ordering: Relaxed -- cumulative evidence counter, no happens-before required.
        self.upstream_opened.fetch_add(1, Ordering::Relaxed);
        if let Some(rtt_ms) = rtt_ms {
            self.tcp_connect_histogram.record(rtt_ms);
        }
        self.update_strings(|s| {
            s.upstream_address = Some(upstream_address.clone());
            s.upstream_rtt_ms = rtt_ms;
        });
    }

    fn on_route_advanced(
        &self,
        target: SocketAddr,
        from_group: usize,
        to_group: usize,
        trigger: u32,
        host: Option<&str>,
    ) {
        let host = host.map(ToOwned::to_owned);
        if is_internet_target(target.ip()) {
            self.route_changes.fetch_add(1, Ordering::Relaxed);
        }
        let target = target.to_string();
        // Ordering: Relaxed -- display-only field; readers tolerate stale group index.
        self.last_route_group.store(to_group.try_into().unwrap_or(i64::MAX), Ordering::Relaxed);
        let message = format!(
            "route advanced target={} from={} to={} trigger={} host={}",
            target,
            from_group,
            to_group,
            trigger,
            host.as_deref().unwrap_or("<none>")
        );
        self.emit_redacted_event(
            "proxy",
            "warn",
            &message,
            &format!("route advanced from={from_group} to={to_group} trigger={trigger}"),
        );
        self.update_strings(|s| {
            s.last_target = Some(target.clone());
            s.last_host = host.clone();
        });
    }

    fn on_adaptive_override(
        &self,
        target: SocketAddr,
        group_index: usize,
        trigger_mask: u32,
        failure_class: &'static str,
        host: Option<&str>,
        reason: &'static str,
    ) {
        let target = target.to_string();
        let host = host.map(ToOwned::to_owned);
        // Ordering: Release -- pairs with Acquire in snapshot(); the flag publishes the trigger/reason strings.
        self.adaptive_override_active.store(true, Ordering::Release);
        // Ordering: Relaxed -- display-only field; readers tolerate stale group index.
        self.last_route_group.store(group_index.try_into().unwrap_or(i64::MAX), Ordering::Relaxed);
        let message = format!(
            "adaptive override active target={} group={} triggerMask={} failureClass={} reason={} host={}",
            target,
            group_index,
            trigger_mask,
            failure_class,
            reason,
            host.as_deref().unwrap_or("<none>")
        );
        self.emit_redacted_event("proxy", "warn", &message, &format!("adaptive override active group={group_index} triggerMask={trigger_mask} failureClass={failure_class} reason={reason}"));
        self.update_strings(|s| {
            s.last_target = Some(target.clone());
            s.last_host = host.clone();
            s.adaptive_trigger_mask = Some(u64::from(trigger_mask));
            s.adaptive_last_trigger = Some(failure_class.to_string());
            s.adaptive_override_reason = Some(reason.to_string());
        });
    }

    fn on_retry_paced(&self, target: SocketAddr, group_index: usize, reason: &'static str, backoff_ms: u64) {
        let target = target.to_string();
        if backoff_ms > 0 {
            // Ordering: Relaxed -- counter read for display only, no happens-before needed.
            self.retry_paced_count.fetch_add(1, Ordering::Relaxed);
        }
        // Ordering: Relaxed -- display-only field; staleness of a few ms is acceptable.
        self.last_retry_backoff_ms.store(backoff_ms, Ordering::Relaxed);
        if reason == "candidate_order_diversified" {
            // Ordering: Relaxed -- counter read for display only, no happens-before needed.
            self.candidate_diversification_count.fetch_add(1, Ordering::Relaxed);
        }
        let message =
            format!("retry pacing target={target} group={group_index} reason={reason} backoffMs={backoff_ms}");
        self.emit_redacted_event(
            "proxy",
            "info",
            &message,
            &format!("retry pacing group={group_index} reason={reason} backoffMs={backoff_ms}"),
        );
        {
            let reason_str = reason.to_string();
            self.update_strings(|s| {
                s.last_target = Some(target.clone());
                s.last_retry_reason = Some(reason_str.clone());
            });
        }
    }

    fn on_host_autolearn_state(
        &self,
        enabled: bool,
        learned_host_count: usize,
        penalized_host_count: usize,
        blocked_host_count: usize,
        last_block_signal: Option<&str>,
        last_block_provider: Option<&str>,
    ) {
        // Ordering: Release -- pairs with Acquire in snapshot(); readers see the host counts alongside the flag.
        self.autolearn_enabled.store(enabled, Ordering::Release);
        // Ordering: Relaxed -- counters read for display only, no happens-before needed.
        self.learned_host_count.store(learned_host_count as u64, Ordering::Relaxed);
        // Ordering: Relaxed -- counter read for display only, no happens-before needed.
        self.penalized_host_count.store(penalized_host_count as u64, Ordering::Relaxed);
        // Ordering: Relaxed -- counter read for display only, no happens-before needed.
        self.blocked_host_count.store(blocked_host_count as u64, Ordering::Relaxed);
        self.update_strings(|s| {
            s.last_block_signal = last_block_signal.map(ToOwned::to_owned);
            s.last_block_provider = last_block_provider.map(ToOwned::to_owned);
        });
    }

    fn on_host_autolearn_event(&self, action: &'static str, host: Option<&str>, group_index: Option<usize>) {
        let host = host.map(ToOwned::to_owned);
        // Ordering: Relaxed -- display-only field; readers tolerate stale group index.
        self.last_autolearn_group
            .store(group_index.and_then(|value| i64::try_from(value).ok()).unwrap_or(-1), Ordering::Relaxed);
        let level = if matches!(action, "group_penalized" | "host_blocked") { "warn" } else { "info" };
        let message = format!(
            "autolearn action={} host={} group={}",
            action,
            host.as_deref().unwrap_or("<none>"),
            group_index.map_or_else(|| "<none>".to_string(), |value| value.to_string())
        );
        self.emit_redacted_event(
            "autolearn",
            level,
            &message,
            &format!("autolearn action={action} group={group_index:?}"),
        );
        {
            let action_str = action.to_string();
            self.update_strings(|s| {
                s.last_autolearn_host = host.clone();
                s.last_autolearn_action = Some(action_str.clone());
            });
        }
    }

    fn on_telegram_dc_detected(&self, target: SocketAddr, dc: u8) {
        let target = target.to_string();
        let message = format!("telegram dc detected target={target} dc={dc}");
        self.emit_redacted_event("proxy", "info", &message, &format!("telegram dc detected dc={dc}"));
        self.update_strings(|s| s.last_target = Some(target.clone()));
    }

    fn on_ws_tunnel_escalation(&self, target: SocketAddr, dc: u8, success: bool) {
        let target = target.to_string();
        let level = if success { "info" } else { "warn" };
        let result = if success { "success" } else { "failed" };
        let message = format!("ws tunnel escalation target={target} dc={dc} result={result}");
        self.emit_redacted_event("proxy", level, &message, &format!("ws tunnel escalation dc={dc} result={result}"));
        self.update_strings(|s| s.last_target = Some(target.clone()));
    }

    fn on_ws_tunnel_fake_sni_active(&self, target: SocketAddr, dc: u8) {
        let target = target.to_string();
        // Ordering: Relaxed -- display-only cumulative counter; readers tolerate stale reads.
        self.ws_tunnel_fake_sni_active.fetch_add(1, Ordering::Relaxed);
        let message = format!("ws tunnel fake-sni handshake target={target} dc={dc}");
        self.emit_redacted_event("proxy", "warn", &message, &format!("ws tunnel fake-sni handshake dc={dc}"));
        self.update_strings(|s| s.last_target = Some(target.clone()));
    }

    fn on_quic_migration_status(&self, target: SocketAddr, status: &'static str, reason: &'static str) {
        let target = target.to_string();
        let message = format!("quic migration target={target} status={status} reason={reason}");
        self.emit_redacted_event("proxy", "info", &message, &format!("quic migration status={status} reason={reason}"));
        self.update_strings(|s| {
            s.last_target = Some(target.clone());
            s.quic_migration_status = Some(status.to_string());
            s.quic_migration_reason = Some(reason.to_string());
        });
    }

    fn on_morph_hint_applied(&self, target: SocketAddr, policy_id: &str, family: &str) {
        let target = target.to_string();
        let message = format!("morph hint applied target={target} policyId={policy_id} family={family}");
        self.emit_redacted_event("proxy", "info", &message, &format!("morph hint applied family={family}"));
        self.update_strings(|s| {
            s.last_target = Some(target.clone());
            s.morph_hint_family = Some(family.to_string());
        });
    }

    fn on_morph_rollback(&self, target: SocketAddr, policy_id: &str, reason: &str) {
        let target = target.to_string();
        let message = format!("morph rollback target={target} policyId={policy_id} reason={reason}");
        self.emit_redacted_event("proxy", "warn", &message, &format!("morph rollback reason={reason}"));
        self.update_strings(|s| {
            s.last_target = Some(target.clone());
            s.morph_rollback_reason = Some(reason.to_string());
        });
    }

    fn on_direct_path_learning_signal(
        &self,
        authority: &str,
        ip_set_digest: &str,
        event: &'static str,
        strategy_family: Option<&str>,
        app_scope: Option<&str>,
    ) {
        let signal = DirectPathLearningSignal {
            authority: authority.trim().to_ascii_lowercase(),
            ip_set_digest: ip_set_digest.trim().to_ascii_lowercase(),
            event: event.to_string(),
            strategy_family: strategy_family.map(ToOwned::to_owned),
            captured_at: now_ms(),
            app_scope: app_scope.map(ToOwned::to_owned),
        };
        if let Ok(mut signals) = self.direct_path_learning_signals.lock() {
            signals.push(signal);
        }
    }
}

impl ProxyTelemetryState {
    fn count_failure_family(&self, class: FailureClass) {
        match class {
            FailureClass::DnsTampering | FailureClass::DnsResolutionFailure => {
                // Ordering: Relaxed -- counter read for display only, no happens-before needed.
                self.dns_failure_events.fetch_add(1, Ordering::Relaxed);
            }
            FailureClass::TlsAlert | FailureClass::TlsHandshakeFailure | FailureClass::ShadowTlsVersionMismatch => {
                // Ordering: Relaxed -- counter read for display only, no happens-before needed.
                self.tls_failure_events.fetch_add(1, Ordering::Relaxed);
            }
            FailureClass::TcpReset
            | FailureClass::SilentDrop
            | FailureClass::HttpBlockpage
            | FailureClass::QuicBreakage
            | FailureClass::Redirect
            | FailureClass::ConnectFailure
            | FailureClass::StrategyExecutionFailure
            | FailureClass::ConnectionFreeze
            | FailureClass::TuicVersionUnsupported
            | FailureClass::IpBlockSuspect
            | FailureClass::MasqueH3TcpUnsupported
            | FailureClass::ConfirmGoodDpiSuspected => {
                // Ordering: Relaxed -- counter read for display only, no happens-before needed.
                self.connection_failure_events.fetch_add(1, Ordering::Relaxed);
            }
            FailureClass::CapabilitySkipped | FailureClass::Unknown => {}
        }
    }
}

fn is_transient_network_error(error: &std::io::Error) -> bool {
    matches!(
        error.raw_os_error(),
        Some(
            libc::ENETUNREACH
                | libc::EHOSTUNREACH
                | libc::ETIMEDOUT
                | libc::ECONNREFUSED
                | libc::ECONNRESET
                | libc::ECONNABORTED
                | libc::ENETDOWN
                | libc::EPIPE
        )
    )
}

fn is_internet_target(ip: IpAddr) -> bool {
    match ip.to_canonical() {
        IpAddr::V4(ip) => !(ip.is_private() || ip.is_loopback() || ip.is_link_local() || ip.is_unspecified()),
        IpAddr::V6(ip) => {
            !(ip.is_loopback() || ip.is_unique_local() || ip.is_unicast_link_local() || ip.is_unspecified())
        }
    }
}

#[cfg(test)]
mod tests {
    use ripdpi_runtime_api::{RuntimeTelemetryEvent, RuntimeTelemetrySink};

    use super::ProxyTelemetryState;

    #[test]
    fn app_scope_is_additive_and_absent_for_unattributed_signals() {
        let state = ProxyTelemetryState::new(None);
        state.on_event(RuntimeTelemetryEvent::DirectPathLearningSignal {
            authority: "shared.example:443",
            ip_set_digest: "digest",
            event: "QUIC_SUCCESS",
            strategy_family: None,
            app_scope: None,
        });
        state.on_event(RuntimeTelemetryEvent::DirectPathLearningSignal {
            authority: "shared.example:443",
            ip_set_digest: "digest",
            event: "QUIC_SUCCESS",
            strategy_family: None,
            app_scope: Some("e0d09c2c-56cb-4e60-a168-0e069aa6be15"),
        });
        let signals = state.direct_path_learning_signals.lock().expect("signals");
        let unscoped = serde_json::to_value(&signals[0]).expect("unscoped signal");
        let scoped = serde_json::to_value(&signals[1]).expect("scoped signal");
        assert!(unscoped.get("appScope").is_none());
        assert_eq!(scoped["appScope"], "e0d09c2c-56cb-4e60-a168-0e069aa6be15");
        assert_eq!(unscoped["authority"], scoped["authority"]);
    }
}
