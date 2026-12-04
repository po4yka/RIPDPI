use ripdpi_config::UdpChainStepKind;
use ripdpi_packets::IS_UDP;

use crate::{ProxyUiConfig, ProxyUiUdpChainStep, runtime_config_from_ui};

#[test]
fn udp_group_applies_edition_ipv4_id_policy() {
    for (name, expected) in [
        ("seq", ripdpi_packets::IpIdMode::Seq),
        ("seqgroup", ripdpi_packets::IpIdMode::SeqGroup),
        ("rnd", ripdpi_packets::IpIdMode::Rnd),
        ("zero", ripdpi_packets::IpIdMode::Zero),
    ] {
        let mut ui = ProxyUiConfig::default();
        ui.protocols.desync_udp = true;
        ui.fake_packets.ip_id_mode = name.to_string();
        ui.chains.udp_steps = vec![ProxyUiUdpChainStep {
            kind: "ipfrag2_udp".to_string(),
            count: 0,
            split_bytes: 8,
            activation_filter: None,
            ipv6_extension_profile: "none".to_string(),
        }];

        let config = runtime_config_from_ui(ui).expect("valid UDP fragmentation config");
        let group = config.groups.iter().find(|group| group.matches.proto == IS_UDP).expect("UDP group");

        assert_eq!(group.actions.ip_id_mode, cfg!(feature = "privileged-packets").then_some(expected), "{name}");
    }
}

#[test]
fn udp_group_preserves_configured_fixed_fake_ttl() {
    for (ttl, adaptive, fallback) in
        [(1u8, false, 8), (23, false, 8), (255, false, 8), (1, true, 8), (11, true, 8), (255, true, 1), (11, true, 255)]
    {
        let mut ui = ProxyUiConfig::default();
        ui.protocols.desync_udp = true;
        ui.fake_packets.fake_ttl = i32::from(ttl);
        ui.fake_packets.adaptive_fake_ttl_enabled = adaptive;
        ui.fake_packets.adaptive_fake_ttl_fallback = fallback;
        ui.chains.udp_steps = vec![ProxyUiUdpChainStep {
            kind: "quic_crypto_split".to_string(),
            count: 1,
            split_bytes: 0,
            activation_filter: None,
            ipv6_extension_profile: "none".to_string(),
        }];

        let config = runtime_config_from_ui(ui).expect("valid UDP split config");
        let group = config
            .groups
            .iter()
            .find(|group| {
                group.matches.proto == IS_UDP
                    && group.actions.udp_chain.iter().any(|step| step.kind == UdpChainStepKind::QuicCryptoSplit)
            })
            .expect("UDP split group");

        assert_eq!(group.actions.ttl, Some(ttl));
        assert_eq!(group.actions.auto_ttl, None);
    }
}

#[test]
fn udp_group_rejects_invalid_fixed_ttl_even_with_valid_adaptive_fallback() {
    let mut ui = ProxyUiConfig::default();
    ui.protocols.desync_udp = true;
    ui.fake_packets.fake_ttl = 256;
    ui.fake_packets.adaptive_fake_ttl_enabled = true;
    ui.fake_packets.adaptive_fake_ttl_fallback = 8;
    assert!(runtime_config_from_ui(ui).is_err());
}
