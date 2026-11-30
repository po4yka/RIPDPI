use std::io;

use url::Url;

use crate::auth::provider_adapter::build_static_auth_header;
use crate::config::{MasqueAuthMode, MasqueConfig};
use crate::transport::tls::{apply_h2_client_auth, load_client_identity};
use crate::transport::url::parse_proxy_origin;

pub(crate) fn validate_config(config: &MasqueConfig) -> io::Result<()> {
    if let Some(mode) = config.auth_mode.as_deref().map(str::trim).filter(|value| !value.is_empty()) {
        match mode.to_ascii_lowercase().as_str() {
            "none" | "bearer" | "preshared" | "privacy_pass" | "cloudflare_mtls" => {}
            _ => {
                return Err(io::Error::new(
                    io::ErrorKind::InvalidInput,
                    format!("unsupported MASQUE auth mode {mode:?}"),
                ));
            }
        }
    }
    let _ = parse_proxy_origin(config)?;
    let _ = build_static_auth_header(config)?;
    // TCP always rides H2, and H2 presents a configured client certificate in
    // every auth mode, so the boring identity must load whenever one is set.
    if has_client_certificate(config) {
        let mut builder = ripdpi_tls_profiles::configure_builder(&config.tls_fingerprint_profile)
            .map_err(|error| io::Error::other(format!("failed to build H2 TLS profile: {error}")))?;
        apply_h2_client_auth(&mut builder, config)?;
    }
    match config.effective_auth_mode() {
        MasqueAuthMode::CloudflareMtls => {
            let _ = load_client_identity(config)?;
        }
        MasqueAuthMode::PrivacyPass => {
            if config.socket_protection == ripdpi_native_protect::SocketProtectionPolicy::VpnRequired {
                return Err(io::Error::new(
                    io::ErrorKind::Unsupported,
                    "MASQUE Privacy Pass provider fetch cannot protect its HTTP client sockets in VPN mode",
                ));
            }
            let provider_url =
                config.privacy_pass_provider_url.as_ref().filter(|value| !value.trim().is_empty()).ok_or_else(
                    || {
                        io::Error::new(
                            io::ErrorKind::InvalidInput,
                            "MASQUE privacy_pass mode requires a deployer-supplied token provider URL",
                        )
                    },
                )?;
            let parsed = Url::parse(provider_url).map_err(|error| {
                io::Error::new(io::ErrorKind::InvalidInput, format!("invalid Privacy Pass provider URL: {error}"))
            })?;
            let is_https = parsed.scheme() == "https";
            let is_loopback_http = parsed.scheme() == "http"
                && parsed.host_str().is_some_and(|host| matches!(host, "127.0.0.1" | "localhost" | "::1"));
            if !(is_https || is_loopback_http) {
                return Err(io::Error::new(
                    io::ErrorKind::InvalidInput,
                    "Privacy Pass provider URL must use https unless it targets loopback for local testing",
                ));
            }
        }
        MasqueAuthMode::None | MasqueAuthMode::Bearer | MasqueAuthMode::Preshared => {}
    }
    Ok(())
}

fn has_client_certificate(config: &MasqueConfig) -> bool {
    config.client_certificate_chain_pem.as_deref().is_some_and(|value| !value.trim().is_empty())
}
