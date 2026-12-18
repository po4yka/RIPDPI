#![forbid(unsafe_code)]

pub mod auth;
pub mod capsule;
mod client;
pub mod config;
mod connect;
pub mod migration;
mod privacy_pass;
mod request;
mod response;
mod transport;
mod udp;
mod udp_relay;
mod validation;

pub use auth::provider_adapter;
pub use connect::MasqueClient;
pub use transport::AsyncIo;
pub use udp::MasqueQuicPathSnapshot;
pub use udp_relay::MasqueUdpRelay;

#[cfg(test)]
mod tests;
