#![forbid(unsafe_code)]

mod carrier;
mod client;
mod config;
mod connect;
mod error;
mod hopping_socket;
mod migration;
pub mod quic_transport;
mod realm;
mod tcp;
#[cfg(test)]
mod test_server;
mod tls_quic;
mod udp;
mod varint;

pub use config::{
    Config, HopIntervalTelemetry, MAX_HOP_INTERVAL_MILLIS, MIN_HOP_INTERVAL_MILLIS, PortHoppingConfig,
    PortHoppingWindow,
};
pub use connect::{HysteriaClient, connect};
pub use error::{HysteriaError, Result};
pub use quic_transport::{
    CertificatePinSha256, H3ClientParts, H3ConnectKind, H3Transport, QuicBiStream, QuicDatagramTransport,
    QuicTransport, QuicTransportConfig, build_client_udp_socket, build_client_udp_socket_with_policy,
    build_connect_request, build_quic_endpoint, maybe_rebind_endpoint, parse_certificate_pin_sha256,
};
pub use realm::RealmConfig;
pub use tcp::DuplexStream;
pub use udp::UdpSession;
