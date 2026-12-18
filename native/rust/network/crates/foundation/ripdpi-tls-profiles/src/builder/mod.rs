use boring::ssl::{SslConnector, SslConnectorBuilder, SslMethod, SslVerifyMode};

use crate::{Error, catalog, cert_blocklist, invariants::validate_profile_config};

mod apply;
mod trust;

/// Returns a configured builder that the caller can further customize before
/// calling `.build()`. Use this when you need to set additional options
/// (e.g., custom verify callback, session_id).
pub fn configure_builder(profile: &str) -> Result<SslConnectorBuilder, Error> {
    let mut builder = SslConnector::builder(SslMethod::tls())?;
    let config = catalog::lookup_profile(profile);
    validate_profile_config(config)?;
    apply::apply_profile(&mut builder, config)?;
    trust::seed_default_trust(&mut builder)?;
    cert_blocklist::install_cert_blocklist(&mut builder);
    Ok(builder)
}

/// Returns a finalized `SslConnector` for synchronous TLS connections.
pub fn build_connector(profile: &str, verify: bool) -> Result<SslConnector, Error> {
    let mut builder = configure_builder(profile)?;
    if !verify {
        builder.set_verify(SslVerifyMode::NONE);
    }
    Ok(builder.build())
}
