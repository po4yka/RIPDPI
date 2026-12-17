use ripdpi_proxy_runtime_adapter::model::config::FirstResponseSettings;
use ripdpi_proxy_runtime_adapter::protocol_payload::FirstResponseBoundaryTracker;
pub(in crate::runtime) use ripdpi_proxy_runtime_adapter::protocol_payload::tls_server_hello_version;
#[cfg(test)]
use ripdpi_proxy_runtime_adapter::protocol_payload::{
    DEFAULT_FAKE_TLS, FIRST_TLS_CLIENT_HELLO_ASSEMBLY_TIMEOUT, FIRST_TLS_CLIENT_HELLO_BYTES_LIMIT,
    OutboundTlsClientHelloAssembler, TlsRecordBoundaryTracker,
};

pub(in crate::runtime) type RuntimeFirstResponseBoundaryTracker = FirstResponseBoundaryTracker;
#[cfg(test)]
pub(in crate::runtime) type RuntimeOutboundTlsClientHelloAssembler = OutboundTlsClientHelloAssembler;
#[cfg(test)]
pub(in crate::runtime) type RuntimeTlsRecordBoundaryTracker = TlsRecordBoundaryTracker;
#[cfg(test)]
pub(in crate::runtime) const RUNTIME_DEFAULT_FAKE_TLS: &[u8] = DEFAULT_FAKE_TLS;
#[cfg(test)]
pub(in crate::runtime) const RUNTIME_FIRST_TLS_CLIENT_HELLO_ASSEMBLY_TIMEOUT: std::time::Duration =
    FIRST_TLS_CLIENT_HELLO_ASSEMBLY_TIMEOUT;
#[cfg(test)]
pub(in crate::runtime) const RUNTIME_FIRST_TLS_CLIENT_HELLO_BYTES_LIMIT: usize = FIRST_TLS_CLIENT_HELLO_BYTES_LIMIT;

pub(in crate::runtime::state) fn runtime_first_response_boundary_tracker(
    request: &[u8],
    settings: FirstResponseSettings,
) -> RuntimeFirstResponseBoundaryTracker {
    FirstResponseBoundaryTracker::for_request(request, settings)
}
