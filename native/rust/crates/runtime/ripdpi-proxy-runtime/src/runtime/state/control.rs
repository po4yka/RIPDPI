use super::*;

impl RuntimeState {
    pub(in crate::runtime) fn network_reprobe_enabled(&self) -> bool {
        self.network_reprobe_settings.enabled
    }
    pub(in crate::runtime) fn network_reprobe_protect_path(&self) -> Option<String> {
        self.network_reprobe_settings.protect_path.clone()
    }
    pub(in crate::runtime) fn encrypted_dns_ip_answers_for_host(
        &self,
        host: &str,
    ) -> io::Result<RuntimeEncryptedDnsIpAnswers> {
        self.require_public_name(host)?;
        self.evidence_dns_resolvers
            .for_host(
                host,
                self.runtime_context.as_ref(),
                self.response_failure_evidence_settings.protect_path.as_deref(),
                self.current_network_snapshot(),
            )?
            .ipv4_answers(&|| self.shutdown_requested())
    }
    pub(in crate::runtime) fn shutdown_requested(&self) -> bool {
        self.control.as_ref().map_or_else(crate::process::shutdown_requested, |control| control.shutdown_requested())
    }
    pub(in crate::runtime) fn has_embedded_control(&self) -> bool {
        self.control.is_some()
    }
    pub(in crate::runtime) fn current_network_snapshot(&self) -> Option<NetworkSnapshot> {
        self.control.as_ref().and_then(|control| control.current_network_snapshot())
    }
    pub(in crate::runtime) fn should_reprobe_network(&self, snapshot: &NetworkSnapshot) -> bool {
        self.reprobe_tracker.check_snapshot(snapshot)
    }
    pub(in crate::runtime) fn block_signal_confirmation_allowed(&self) -> bool {
        self.current_network_snapshot().is_none_or(|snapshot| snapshot.validated && !snapshot.captive_portal)
    }
    pub(super) fn dns_lookup<'a>(
        &self,
        host: &'a str,
        protect_path: Option<&str>,
    ) -> io::Result<ripdpi_proxy_runtime_adapter::ws_bootstrap::ProxyHostLookup<'a>> {
        self.require_public_name(host)?;
        self.dns_resolvers.for_host(host, self.runtime_context.as_ref(), protect_path, self.current_network_snapshot())
    }
}
