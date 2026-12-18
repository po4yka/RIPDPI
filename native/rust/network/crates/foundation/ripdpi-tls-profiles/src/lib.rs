#![forbid(unsafe_code)]

use thiserror::Error;

#[cfg(feature = "boring")]
mod builder;
mod catalog;
pub mod cert_blocklist;
pub mod ech;
mod invariants;
mod pq_kem;
mod profile;
mod reality_ech;
mod record_choreography;
mod rotation;
mod server_name;

#[cfg(test)]
mod tests;

pub use ech::{
    EchConfigError, EchFacadeError, EchLookupOutcome, EchLookupRequest, EchLookupTransport, EchOutboundError,
    EchPolicy, EchPublicNameVerifier, EchRejectedHandshake, EchRetryState, EchSetup, OutboundEchBackend,
    OutboundEchConfig, OutboundEchResolver,
};
pub use pq_kem::{
    SECP256R1_GROUP_ID, X25519_GROUP_ID, X25519MLKEM768_GROUP_ID, normalize_kem_groups, note_pq_kem_negotiation,
    pq_kem_negotiated_count,
};
pub use reality_ech::{CoverEchEvidence, RealityEchParity, reality_ech_parity};
pub use record_choreography::{
    RecordChoreography, TlsTemplateFirstFlightPlan, apply_record_choreography, plan_first_flight,
    planned_record_payload_boundaries, planned_record_payload_lengths, selected_record_choreography,
};
pub use rotation::{
    ROTATING_PROFILE_MARKER, RotatingProfileSelector, fingerprint_rotation_count, is_rotating_profile,
    resolve_connection_profile, select_profile_for_connection, select_rotated_profile, select_rotated_profile_with_set,
};
pub use server_name::normalize_server_name;
#[cfg(feature = "boring")]
pub use {
    builder::{build_connector, configure_builder},
    pq_kem::apply_kem_groups,
};
pub use {
    catalog::{
        AVAILABLE_PROFILES, ProfileCatalog, ProfileInvariantStatus, ProfileMetadata, ProfileParityTargets,
        ProfileTemplateMetadata, profile_catalog, profile_metadata,
    },
    profile::{ProfileConfig, TlsVersion},
};

#[derive(Debug, Error)]
pub enum Error {
    #[cfg(feature = "boring")]
    #[error("BoringSSL error: {0}")]
    Ssl(#[from] boring::error::ErrorStack),
    #[error("TLS profile invariant failed for {profile}: {reason}")]
    Invariant { profile: &'static str, reason: &'static str },
    #[error("invalid TLS server name: {reason}")]
    InvalidServerName { reason: &'static str },
}

pub fn profile_catalog_version() -> &'static str {
    catalog::profile_catalog().version
}

pub fn selected_profile_metadata(profile: &str) -> ProfileMetadata {
    catalog::profile_metadata(profile)
}

pub fn selected_profile_config(profile: &str) -> &'static ProfileConfig {
    catalog::lookup_profile(profile)
}

/// Invariant gate over a profile input name. Accepts every published
/// [`AVAILABLE_PROFILES`] entry plus the documented `"native_default"` alias.
/// Unknown names fail even though connection-time lookup falls back to
/// `chrome_stable`, so configuration typos stay visible at validation time.
pub fn profile_invariants_pass(profile: &str) -> bool {
    catalog::is_known_profile_input(profile)
        && invariants::validate_profile_config(catalog::lookup_profile(profile)).is_ok()
}
