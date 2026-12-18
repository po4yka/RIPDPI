#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TlsVersion {
    Tls12,
    Tls13,
}

/// Configuration for a browser-labelled TLS preset. Fields describe the intended
/// template, not verified browser parity or effective consumer output.
pub struct ProfileConfig {
    pub name: &'static str,
    pub browser_family: &'static str,
    pub browser_track: &'static str,
    pub alpn_template: &'static str,
    pub extension_order_family: &'static str,
    pub grease_style: &'static str,
    pub supported_groups_profile: &'static str,
    pub key_share_profile: &'static str,
    pub record_choreography: &'static str,
    pub ech_capable: bool,
    pub ech_bootstrap_policy: &'static str,
    pub ech_bootstrap_resolver_id: Option<&'static str>,
    pub ech_outer_extension_policy: &'static str,
    pub cipher_list_tls12: &'static str,
    /// Desired TLS 1.3 suite order for reference only. The pinned BoringSSL C API
    /// supports custom order, but boring 5.3.0 has no safe wrapper. This field is
    /// not applied, so the hardware-dependent backend default remains effective.
    pub ciphersuites_tls13: &'static str,
    pub curves: &'static str,
    pub sigalgs: &'static str,
    pub alpn: &'static [&'static [u8]],
    pub grease_enabled: bool,
    pub permute_extensions: bool,
    pub min_version: TlsVersion,
    pub max_version: TlsVersion,
    /// Reference value for static profile checks, not a measured TLS record size.
    pub client_hello_size_hint: usize,
    pub ja3_parity_target: &'static str,
    pub ja4_parity_target: &'static str,
}
