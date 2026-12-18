#![forbid(unsafe_code)]

mod client;
mod config;
mod connect;
mod endpoint;
mod migration;
mod protocol;
mod tcp;
#[cfg(test)]
mod tests;
mod udp;

pub use config::Config;
pub use connect::TuicClient;
pub use protocol::{ProtocolVersion, TuicFailureKind, TuicHandshakeError, classify_failure_payload};
pub use tcp::DuplexStream;
pub use udp::UdpSession;
