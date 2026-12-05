use std::net::SocketAddr;
use std::sync::RwLock;

use super::{DirectPathLearningObserver, DirectPathLearningState};
use crate::policy_port::DirectPathLearningPort;
use crate::runtime_policy::TransportProtocol;

#[derive(Default)]
pub struct DirectPathLearning(RwLock<DirectPathLearningState>);

impl DirectPathLearning {
    fn update(&self, change: impl FnOnce(&mut DirectPathLearningState)) {
        if let Ok(mut state) = self.0.write() {
            change(&mut state);
        }
    }
}

impl DirectPathLearningPort for DirectPathLearning {
    fn note_direct_path_transport_attempt(
        &self,
        host: Option<&str>,
        targets: &[SocketAddr],
        transport: TransportProtocol,
        app_scope: Option<&str>,
    ) {
        self.update(|state| state.note_transport_attempt(host, targets, transport, app_scope));
    }

    fn note_direct_path_udp_suppressed(
        &self,
        host: Option<&str>,
        targets: &[SocketAddr],
        now_ms: u64,
        app_scope: Option<&str>,
    ) {
        self.update(|state| state.note_udp_suppressed(host, targets, now_ms, app_scope));
    }

    fn note_direct_path_udp_failure(&self, host: Option<&str>, targets: &[SocketAddr], app_scope: Option<&str>) {
        self.update(|state| state.note_udp_failure(host, targets, app_scope));
    }

    fn note_direct_path_owned_stack_required(
        &self,
        host: Option<&str>,
        targets: &[SocketAddr],
        observer: Option<&dyn DirectPathLearningObserver>,
        app_scope: Option<&str>,
    ) {
        self.update(|state| state.note_owned_stack_required(observer, host, targets, app_scope));
    }

    fn note_direct_path_quic_success(
        &self,
        host: Option<&str>,
        targets: &[SocketAddr],
        observer: Option<&dyn DirectPathLearningObserver>,
        app_scope: Option<&str>,
    ) {
        self.update(|state| state.note_quic_success(observer, host, targets, app_scope));
    }

    fn note_direct_path_tcp_success(
        &self,
        host: Option<&str>,
        targets: &[SocketAddr],
        strategy_family: Option<&str>,
        observer: Option<&dyn DirectPathLearningObserver>,
        app_scope: Option<&str>,
    ) {
        self.update(|state| state.note_tcp_success(observer, host, targets, strategy_family, app_scope));
    }

    fn note_direct_path_tls_post_client_hello_failure(
        &self,
        host: Option<&str>,
        targets: &[SocketAddr],
        app_scope: Option<&str>,
    ) {
        self.update(|state| state.note_tls_post_client_hello_failure(host, targets, app_scope));
    }

    fn note_direct_path_all_ips_failed(
        &self,
        host: Option<&str>,
        targets: &[SocketAddr],
        observer: Option<&dyn DirectPathLearningObserver>,
        app_scope: Option<&str>,
    ) {
        self.update(|state| state.note_all_ips_failed(observer, host, targets, app_scope));
    }

    fn emit_due_direct_path_learning_timeouts(&self, now_ms: u64, observer: Option<&dyn DirectPathLearningObserver>) {
        if !self.0.read().is_ok_and(|state| state.has_due_timeouts(now_ms)) {
            return;
        }
        self.update(|state| state.emit_due_timeouts(observer, now_ms));
    }
}
