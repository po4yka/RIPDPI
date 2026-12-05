use super::base::plain_direct_probe_config;
use ripdpi_proxy_config::{ProxyUiConfig, ProxyUiUdpChainStep};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum QuicCandidate<'a> {
    FakeBurst(bool, &'a str),
    Ipfrag,
    IpfragIpv6Ext(&'a str),
    SniSplit,
    FakeVersion,
    DummyPrepend,
    CryptoSplit,
    PaddingLadder,
    VersionNegotiationDecoy,
    MultiInitialRealistic,
}

impl QuicCandidate<'_> {
    pub fn config(self, base: &ProxyUiConfig) -> ProxyUiConfig {
        match self {
            Self::FakeBurst(enabled, profile) => build_quic_candidate(base, enabled, profile),
            Self::Ipfrag => build_quic_ipfrag_candidate(base),
            Self::IpfragIpv6Ext(profile) => build_quic_ipfrag_candidate_with_ipv6_ext(base, profile),
            Self::SniSplit => build_quic_sni_split_candidate(base),
            Self::FakeVersion => build_quic_fake_version_candidate(base),
            Self::DummyPrepend => build_quic_dummy_prepend_candidate(base),
            Self::CryptoSplit => build_quic_crypto_split_candidate(base),
            Self::PaddingLadder => build_quic_padding_ladder_candidate(base),
            Self::VersionNegotiationDecoy => build_quic_version_negotiation_decoy_candidate(base),
            Self::MultiInitialRealistic => build_quic_multi_initial_realistic_candidate(base),
        }
    }
}

fn build_quic_candidate(base_tcp: &ProxyUiConfig, enabled: bool, profile: &str) -> ProxyUiConfig {
    let mut config = plain_direct_probe_config(base_tcp);
    config.protocols.desync_udp = enabled;
    config.chains.udp_steps = if enabled {
        vec![ProxyUiUdpChainStep {
            kind: "fake_burst".to_string(),
            count: 4,
            split_bytes: 0,
            activation_filter: None,
            ipv6_extension_profile: "none".to_string(),
        }]
    } else {
        Vec::new()
    };
    config.quic.fake_profile = profile.to_string();
    config.quic.fake_host.clear();
    config
}
fn build_quic_ipfrag_candidate(base_tcp: &ProxyUiConfig) -> ProxyUiConfig {
    let mut config = plain_direct_probe_config(base_tcp);
    config.protocols.desync_udp = true;
    config.chains.udp_steps = vec![ProxyUiUdpChainStep {
        kind: "ipfrag2_udp".to_string(),
        count: 0,
        split_bytes: 8,
        activation_filter: None,
        ipv6_extension_profile: "none".to_string(),
    }];
    config.quic.fake_profile = "disabled".to_string();
    config.quic.fake_host.clear();
    config
}

fn build_quic_ipfrag_candidate_with_ipv6_ext(base_tcp: &ProxyUiConfig, profile: &str) -> ProxyUiConfig {
    let mut config = build_quic_ipfrag_candidate(base_tcp);
    if let Some(step) = config.chains.udp_steps.first_mut() {
        step.ipv6_extension_profile = profile.to_string();
    }
    config
}
fn build_quic_sni_split_candidate(base_tcp: &ProxyUiConfig) -> ProxyUiConfig {
    let mut config = plain_direct_probe_config(base_tcp);
    config.protocols.desync_udp = true;
    config.chains.udp_steps = vec![ProxyUiUdpChainStep {
        kind: "quic_sni_split".to_string(),
        count: 1,
        split_bytes: 0,
        activation_filter: None,
        ipv6_extension_profile: "none".to_string(),
    }];
    config.quic.fake_profile = "compat_default".to_string();
    config.quic.fake_host.clear();
    config
}

fn build_quic_fake_version_candidate(base_tcp: &ProxyUiConfig) -> ProxyUiConfig {
    let mut config = plain_direct_probe_config(base_tcp);
    config.protocols.desync_udp = true;
    config.chains.udp_steps = vec![ProxyUiUdpChainStep {
        kind: "quic_fake_version".to_string(),
        count: 1,
        split_bytes: 0,
        activation_filter: None,
        ipv6_extension_profile: "none".to_string(),
    }];
    config.quic.fake_profile = "compat_default".to_string();
    config.quic.fake_host.clear();
    config
}

fn build_quic_dummy_prepend_candidate(base_tcp: &ProxyUiConfig) -> ProxyUiConfig {
    let mut config = plain_direct_probe_config(base_tcp);
    config.protocols.desync_udp = true;
    config.chains.udp_steps = vec![ProxyUiUdpChainStep {
        kind: "dummy_prepend".to_string(),
        count: 3,
        split_bytes: 0,
        activation_filter: None,
        ipv6_extension_profile: "none".to_string(),
    }];
    config.quic.fake_profile = "compat_default".to_string();
    config.quic.fake_host.clear();
    config
}

fn build_quic_crypto_split_candidate(base_tcp: &ProxyUiConfig) -> ProxyUiConfig {
    build_quic_step_candidate(base_tcp, "quic_crypto_split", 1, 0, "realistic_initial")
}

fn build_quic_padding_ladder_candidate(base_tcp: &ProxyUiConfig) -> ProxyUiConfig {
    build_quic_step_candidate(base_tcp, "quic_padding_ladder", 4, 0, "compat_default")
}

fn build_quic_version_negotiation_decoy_candidate(base_tcp: &ProxyUiConfig) -> ProxyUiConfig {
    build_quic_step_candidate(base_tcp, "quic_version_negotiation_decoy", 1, 0, "compat_default")
}

fn build_quic_multi_initial_realistic_candidate(base_tcp: &ProxyUiConfig) -> ProxyUiConfig {
    build_quic_step_candidate(base_tcp, "quic_multi_initial_realistic", 3, 0, "realistic_initial")
}

fn build_quic_step_candidate(
    base_tcp: &ProxyUiConfig,
    kind: &str,
    count: i32,
    split_bytes: i32,
    fake_profile: &str,
) -> ProxyUiConfig {
    let mut config = plain_direct_probe_config(base_tcp);
    config.protocols.desync_udp = true;
    config.chains.udp_steps = vec![ProxyUiUdpChainStep {
        kind: kind.to_string(),
        count,
        split_bytes,
        activation_filter: None,
        ipv6_extension_profile: "none".to_string(),
    }];
    config.quic.fake_profile = fake_profile.to_string();
    config.quic.fake_host.clear();
    config
}
