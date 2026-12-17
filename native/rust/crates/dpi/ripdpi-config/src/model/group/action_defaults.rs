use ripdpi_packets::{HttpFakeProfile, TlsFakeProfile, UdpFakeProfile};

use super::{DesyncGroupActionSettings, EntropyMode, FakePacketSource, QuicFakeProfile};

impl Default for DesyncGroupActionSettings {
    fn default() -> Self {
        Self {
            http_fake_profile: HttpFakeProfile::CompatDefault,
            tls_fake_profile: TlsFakeProfile::CompatDefault,
            udp_fake_profile: UdpFakeProfile::CompatDefault,
            quic_fake_version: 0x1a2a_3a4a,
            entropy_padding_max: 256,
            ttl: None,
            auto_ttl: None,
            fake_data: None,
            fake_tls_source: FakePacketSource::Profile,
            fake_tls_secondary_profile: None,
            fake_tcp_timestamp_enabled: false,
            fake_tcp_timestamp_delta_ticks: 0,
            fake_offset: None,
            quic_fake_host: None,
            oob_data: None,
            tlsminor: None,
            window_clamp: None,
            wsize: None,
            ip_id_mode: None,
            entropy_padding_target_permil: None,
            shannon_entropy_target_permil: None,
            fake_sni_list: Vec::new(),
            tcp_chain: Vec::new(),
            rotation_policy: None,
            udp_chain: Vec::new(),
            fake_mod: 0,
            fake_tls_size: 0,
            mod_http: 0,
            md5sig: false,
            drop_sack: false,
            quic_bind_low_port: false,
            quic_migrate_after_handshake: false,
            strip_timestamps: false,
            quic_fake_profile: QuicFakeProfile::Disabled,
            entropy_mode: EntropyMode::Disabled,
        }
    }
}
