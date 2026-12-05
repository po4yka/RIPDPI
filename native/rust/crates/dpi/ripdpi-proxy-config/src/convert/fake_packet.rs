use ripdpi_config::{
    EntropyMode, FM_DUPSID, FM_ORIG, FM_PADENCAP, FM_RAND, FM_RNDSNI, FakePacketSource, SeqOverlapFakeMode,
    TcpChainStepKind, TcpStepPayload, WsizeConfig,
};
use ripdpi_packets::IpIdMode;
use ripdpi_packets::{HttpFakeProfile, TlsFakeProfile, UdpFakeProfile};

use crate::types::{
    ADAPTIVE_FAKE_TTL_DEFAULT_FALLBACK, FAKE_TLS_SNI_MODE_FIXED, FAKE_TLS_SNI_MODE_RANDOMIZED,
    FAKE_TLS_SOURCE_CAPTURED_CLIENT_HELLO, FAKE_TLS_SOURCE_PROFILE, IP_ID_MODE_RND, IP_ID_MODE_SEQ,
    IP_ID_MODE_SEQGROUP, IP_ID_MODE_ZERO, ProxyConfigError, ProxyUiFakePacketConfig,
};

use super::legacy_payload_adapter::parse_offset_expr_field;

/// Longest DNS name allowed on the wire (RFC 1035).
const MAX_FAKE_SNI_LEN: usize = 253;

/// Longest label allowed in a DNS name (RFC 1035).
const MAX_FAKE_SNI_LABEL_LEN: usize = 63;

/// RFC 6066 section 3: HostName is an ASCII DNS name without a trailing dot and
/// is never an IP literal. Blank returns `None`: no explicit SNI is requested.
fn normalize_fixed_fake_sni(value: &str) -> Result<Option<String>, ProxyConfigError> {
    if value.trim().is_empty() {
        return Ok(None);
    }
    ripdpi_config::normalize_fake_host_template(value)
        .ok()
        .filter(|host| {
            host.len() <= MAX_FAKE_SNI_LEN && host.split('.').all(|label| label.len() <= MAX_FAKE_SNI_LABEL_LEN)
        })
        .map(Some)
        .ok_or_else(|| ProxyConfigError::InvalidConfig("Invalid fakePackets.fakeSni".to_string()))
}

pub(crate) fn apply_fake_packet_section(
    group: &mut ripdpi_config::DesyncGroup,
    fake_packets: &ProxyUiFakePacketConfig,
    root_mode: bool,
) -> Result<(), ProxyConfigError> {
    apply_ttl_settings(group, fake_packets)?;

    // TCP_MD5SIG needs CAP_NET_ADMIN / root. Gate it on root mode so an
    // unprivileged device never even requests the option (defense in depth: the
    // runtime also degrades gracefully if it is somehow unavailable).
    group.actions.md5sig = fake_packets.md5sig && root_mode;

    // The TLS record-layer minor-version override maps to the optional
    // `tlsminor` action: present only when explicitly enabled. Unlike md5sig it
    // needs no privilege gating — it rewrites a payload byte, not a socket option.
    group.actions.tlsminor = fake_packets.tls_minor_enabled.then_some(fake_packets.tls_minor_value);

    group.actions.http_fake_profile = parse_http_fake_profile(&fake_packets.http_fake_profile)?;
    group.actions.tls_fake_profile = parse_tls_fake_profile(&fake_packets.tls_fake_profile)?;
    group.actions.udp_fake_profile = parse_udp_fake_profile(&fake_packets.udp_fake_profile)?;
    group.actions.fake_tls_source = match fake_packets.fake_tls_source.trim().to_ascii_lowercase().as_str() {
        FAKE_TLS_SOURCE_PROFILE => FakePacketSource::Profile,
        FAKE_TLS_SOURCE_CAPTURED_CLIENT_HELLO => FakePacketSource::CapturedClientHello,
        _ => {
            return Err(ProxyConfigError::InvalidConfig("Invalid fakePackets.fakeTlsSource".to_string()));
        }
    };
    group.actions.fake_tls_secondary_profile = if fake_packets.fake_tls_secondary_profile.trim().is_empty() {
        None
    } else {
        Some(parse_tls_fake_profile(&fake_packets.fake_tls_secondary_profile)?)
    };
    group.actions.fake_tcp_timestamp_enabled = fake_packets.fake_tcp_timestamp_enabled;
    group.actions.fake_tcp_timestamp_delta_ticks = fake_packets.fake_tcp_timestamp_delta_ticks;
    group.actions.drop_sack = fake_packets.drop_sack;
    group.actions.window_clamp = fake_packets.window_clamp.filter(|&clamp| clamp > 0);
    if group.actions.window_clamp.is_some_and(|clamp| clamp > i32::MAX as u32) {
        return Err(ProxyConfigError::InvalidConfig("Invalid fakePackets.windowClamp".to_string()));
    }
    group.actions.wsize = if let Some(window) = fake_packets.wsize_window.filter(|&window| window > 0) {
        let scale = match fake_packets.wsize_scale {
            None | Some(-1) => None,
            Some(value @ 0..=14) => Some(value as u8),
            _ => return Err(ProxyConfigError::InvalidConfig("Invalid fakePackets.wsizeScale".to_string())),
        };
        let config = WsizeConfig { window, scale };
        if config.receive_buffer_size().is_none() {
            return Err(ProxyConfigError::InvalidConfig("Invalid fakePackets.wsizeWindow".to_string()));
        }
        Some(config)
    } else {
        None
    };
    group.actions.strip_timestamps = fake_packets.strip_timestamps;
    group.actions.ip_id_mode = parse_ip_id_mode(&fake_packets.ip_id_mode)?;
    group.actions.quic_bind_low_port = fake_packets.quic_bind_low_port;
    group.actions.quic_migrate_after_handshake = fake_packets.quic_migrate_after_handshake;
    if let Some(version) = fake_packets.quic_fake_version {
        group.actions.quic_fake_version = version;
    }

    group.actions.entropy_mode = match fake_packets.entropy_mode.as_str() {
        "popcount" => EntropyMode::Popcount,
        "shannon" => EntropyMode::Shannon,
        "combined" => EntropyMode::Combined,
        _ => EntropyMode::Disabled,
    };
    if let Some(value) = fake_packets.entropy_padding_target_permil
        && value > 0
    {
        group.actions.entropy_padding_target_permil = Some(value);
    }
    if let Some(value) = fake_packets.entropy_padding_max
        && value > 0
    {
        group.actions.entropy_padding_max = value;
    }
    if let Some(value) = fake_packets.shannon_entropy_target_permil
        && value > 0
    {
        group.actions.shannon_entropy_target_permil = Some(value);
    }

    let rotation_chains = group
        .actions
        .rotation_policy
        .iter()
        .flat_map(|policy| policy.candidates.iter().flat_map(|candidate| candidate.tcp_chain.iter().cloned()));
    // Fakes are built for the base chain, every rotation candidate chain, and
    // seq-overlap steps that use the profile fake mode.
    let has_fake_step = group.effective_tcp_chain().into_iter().chain(rotation_chains).any(|step| match step.kind() {
        TcpChainStepKind::Fake | TcpChainStepKind::FakeSplit | TcpChainStepKind::FakeDisorder => true,
        TcpChainStepKind::SeqOverlap => matches!(
            step.typed_payload(),
            TcpStepPayload::SeqOverlap(payload) if payload.fake_mode == SeqOverlapFakeMode::Profile
        ),
        _ => false,
    });
    let has_oob_step = group
        .effective_tcp_chain()
        .iter()
        .any(|step| matches!(step.kind(), TcpChainStepKind::Oob | TcpChainStepKind::Disoob));

    if has_fake_step {
        let fake_tls_sni_mode = normalize_fake_tls_sni_mode(&fake_packets.fake_tls_sni_mode);
        let fake_offset = parse_offset_expr_field(
            Some(fake_packets.fake_offset_marker.as_str()),
            "0",
            "fakePackets.fakeOffsetMarker",
        )?;
        if !fake_offset.supports_fake_offset() {
            return Err(ProxyConfigError::InvalidConfig("Invalid fakePackets.fakeOffsetMarker".to_string()));
        }

        group.actions.fake_offset = Some(fake_offset);
        if fake_packets.fake_tls_use_original {
            group.actions.fake_mod |= FM_ORIG;
        }
        if fake_packets.fake_tls_randomize {
            group.actions.fake_mod |= FM_RAND;
        }
        if fake_packets.fake_tls_dup_session_id {
            group.actions.fake_mod |= FM_DUPSID;
        }
        if fake_packets.fake_tls_pad_encap {
            group.actions.fake_mod |= FM_PADENCAP;
        }
        if fake_tls_sni_mode == FAKE_TLS_SNI_MODE_RANDOMIZED {
            group.actions.fake_mod |= FM_RNDSNI;
        } else {
            if let Some(host) = normalize_fixed_fake_sni(&fake_packets.fake_sni)? {
                group.actions.fake_sni_list.push(host);
            }
        }
        if fake_packets.fake_tls_size < -65535 || fake_packets.fake_tls_size > 65535 {
            return Err(ProxyConfigError::InvalidConfig("fakeTlsSize must be in -65535..=65535".to_string()));
        }
        group.actions.fake_tls_size = fake_packets.fake_tls_size;
    }

    if has_oob_step {
        group.actions.oob_data = Some(fake_packets.oob_char);
    }

    Ok(())
}

pub fn normalize_fake_tls_sni_mode(value: &str) -> &'static str {
    match value.trim().to_ascii_lowercase().as_str() {
        FAKE_TLS_SNI_MODE_RANDOMIZED => FAKE_TLS_SNI_MODE_RANDOMIZED,
        _ => FAKE_TLS_SNI_MODE_FIXED,
    }
}

pub fn parse_http_fake_profile(value: &str) -> Result<HttpFakeProfile, ProxyConfigError> {
    ripdpi_config::parse_http_fake_profile(value)
        .map_err(|_| ProxyConfigError::InvalidConfig(format!("Unknown httpFakeProfile: {value}")))
}

pub fn parse_tls_fake_profile(value: &str) -> Result<TlsFakeProfile, ProxyConfigError> {
    ripdpi_config::parse_tls_fake_profile(value)
        .map_err(|_| ProxyConfigError::InvalidConfig(format!("Unknown tlsFakeProfile: {value}")))
}

pub fn parse_udp_fake_profile(value: &str) -> Result<UdpFakeProfile, ProxyConfigError> {
    ripdpi_config::parse_udp_fake_profile(value)
        .map_err(|_| ProxyConfigError::InvalidConfig(format!("Unknown udpFakeProfile: {value}")))
}

fn apply_ttl_settings(
    group: &mut ripdpi_config::DesyncGroup,
    fake_packets: &ProxyUiFakePacketConfig,
) -> Result<(), ProxyConfigError> {
    if fake_packets.adaptive_fake_ttl_enabled {
        let delta = i8::try_from(fake_packets.adaptive_fake_ttl_delta)
            .map_err(|_| ProxyConfigError::InvalidConfig("Invalid adaptiveFakeTtlDelta".to_string()))?;
        let min_ttl = u8::try_from(fake_packets.adaptive_fake_ttl_min)
            .map_err(|_| ProxyConfigError::InvalidConfig("Invalid adaptiveFakeTtlMin".to_string()))?;
        let max_ttl = u8::try_from(fake_packets.adaptive_fake_ttl_max)
            .map_err(|_| ProxyConfigError::InvalidConfig("Invalid adaptiveFakeTtlMax".to_string()))?;
        if min_ttl == 0 || max_ttl == 0 || min_ttl > max_ttl {
            return Err(ProxyConfigError::InvalidConfig("Invalid adaptive fake TTL window".to_string()));
        }

        group.actions.auto_ttl = Some(ripdpi_config::AutoTtlConfig { delta, min_ttl, max_ttl });
        let fallback_ttl = if fake_packets.adaptive_fake_ttl_fallback > 0 {
            fake_packets.adaptive_fake_ttl_fallback
        } else if fake_packets.fake_ttl > 0 {
            fake_packets.fake_ttl
        } else {
            ADAPTIVE_FAKE_TTL_DEFAULT_FALLBACK
        };
        group.actions.ttl = Some(
            u8::try_from(fallback_ttl)
                .map_err(|_| ProxyConfigError::InvalidConfig("Invalid adaptiveFakeTtlFallback".to_string()))?,
        );
    } else if fake_packets.fake_ttl > 0 {
        group.actions.ttl = Some(
            u8::try_from(fake_packets.fake_ttl)
                .map_err(|_| ProxyConfigError::InvalidConfig("Invalid fakeTtl".to_string()))?,
        );
    }

    Ok(())
}

fn parse_ip_id_mode(value: &str) -> Result<Option<IpIdMode>, ProxyConfigError> {
    match value.trim().to_ascii_lowercase().as_str() {
        "" => Ok(None),
        IP_ID_MODE_SEQ => Ok(Some(IpIdMode::Seq)),
        IP_ID_MODE_SEQGROUP => Ok(Some(IpIdMode::SeqGroup)),
        IP_ID_MODE_RND => Ok(Some(IpIdMode::Rnd)),
        IP_ID_MODE_ZERO => Ok(Some(IpIdMode::Zero)),
        _ => Err(ProxyConfigError::InvalidConfig(
            "fakePackets.ipIdMode must be seq, seqgroup, rnd, zero, or empty".to_string(),
        )),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn fake_packets_with_md5sig(md5sig: bool) -> ProxyUiFakePacketConfig {
        ProxyUiFakePacketConfig { md5sig, ..Default::default() }
    }

    fn md5sig_after_conversion(md5sig: bool, root_mode: bool) -> bool {
        let mut group = ripdpi_config::DesyncGroup::new(0);
        apply_fake_packet_section(&mut group, &fake_packets_with_md5sig(md5sig), root_mode)
            .expect("fake-packet conversion succeeds");
        group.actions.md5sig
    }

    #[test]
    fn md5sig_passes_through_only_with_root_mode() {
        // Requested + root mode on -> applied (root-only feature is honored).
        assert!(md5sig_after_conversion(true, true));
        // Requested + root mode off -> forced false (non-root baseline).
        assert!(!md5sig_after_conversion(true, false));
        // Not requested -> stays false regardless of root mode.
        assert!(!md5sig_after_conversion(false, true));
        assert!(!md5sig_after_conversion(false, false));
    }

    #[test]
    fn fixed_fake_sni_blank_is_omitted_and_labels_are_capped() {
        assert_eq!(normalize_fixed_fake_sni("").unwrap(), None);
        assert_eq!(normalize_fixed_fake_sni("  \t").unwrap(), None);
        let ok = format!("{}.com", "a".repeat(63));
        assert_eq!(normalize_fixed_fake_sni(&ok).unwrap(), Some(ok.clone()));
        assert!(normalize_fixed_fake_sni(&format!("{}.com", "a".repeat(64))).is_err());
        let mut group = ripdpi_config::DesyncGroup::new(0);
        let fake_packets = ProxyUiFakePacketConfig { fake_sni: " ".to_string(), ..Default::default() };
        apply_fake_packet_section(&mut group, &fake_packets, false).expect("blank fake SNI converts");
        assert!(group.actions.fake_sni_list.is_empty());
    }

    #[test]
    fn window_scale_rejects_out_of_range_values() {
        for scale in [-2, 15, 256] {
            let mut group = ripdpi_config::DesyncGroup::new(0);
            let fake_packets =
                ProxyUiFakePacketConfig { wsize_window: Some(1024), wsize_scale: Some(scale), ..Default::default() };
            assert!(apply_fake_packet_section(&mut group, &fake_packets, false).is_err());
        }
    }

    #[test]
    fn window_options_reject_values_outside_the_socket_domain() {
        for fake_packets in [
            ProxyUiFakePacketConfig { window_clamp: Some(2_147_483_648), ..Default::default() },
            ProxyUiFakePacketConfig { wsize_window: Some(u32::MAX), ..Default::default() },
            ProxyUiFakePacketConfig { wsize_window: Some(262_144), wsize_scale: Some(14), ..Default::default() },
        ] {
            let mut group = ripdpi_config::DesyncGroup::new(0);
            assert!(apply_fake_packet_section(&mut group, &fake_packets, false).is_err());
        }
    }

    #[test]
    fn zero_ui_window_options_remain_disabled() {
        let mut group = ripdpi_config::DesyncGroup::new(0);
        let fake_packets = ProxyUiFakePacketConfig {
            window_clamp: Some(0),
            wsize_window: Some(0),
            wsize_scale: Some(14),
            ..Default::default()
        };

        apply_fake_packet_section(&mut group, &fake_packets, false).expect("disabled windows");

        assert_eq!(group.actions.window_clamp, None);
        assert_eq!(group.actions.wsize, None);
    }

    fn tlsminor_after_conversion(enabled: bool, value: u8) -> Option<u8> {
        let mut group = ripdpi_config::DesyncGroup::new(0);
        let fake_packets =
            ProxyUiFakePacketConfig { tls_minor_enabled: enabled, tls_minor_value: value, ..Default::default() };
        apply_fake_packet_section(&mut group, &fake_packets, false).expect("fake-packet conversion succeeds");
        group.actions.tlsminor
    }

    #[test]
    fn tlsminor_present_only_when_enabled() {
        // Enabled -> Some(value); the override byte rides through unchanged.
        assert_eq!(tlsminor_after_conversion(true, 3), Some(3));
        assert_eq!(tlsminor_after_conversion(true, 0), Some(0));
        // Disabled -> None, regardless of the carried value (the byte is ignored).
        assert_eq!(tlsminor_after_conversion(false, 3), None);
        assert_eq!(tlsminor_after_conversion(false, 0), None);
        // No privilege gating: enabled stays enabled even without root mode (the
        // helper above passes root_mode = false).
    }
}
