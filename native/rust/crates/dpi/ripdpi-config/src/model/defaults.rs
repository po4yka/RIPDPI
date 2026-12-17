use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, TcpListener};

use crate::{HOST_AUTOLEARN_DEFAULT_MAX_HOSTS, HOST_AUTOLEARN_DEFAULT_PENALTY_TTL_SECS};

use super::{
    DestinationRoutingPolicy, DesyncGroup, HostAutolearnSettings, ListenConfig, QuicInitialMode,
    RuntimeAdaptiveSettings, RuntimeConfig, RuntimeNetworkSettings, RuntimeProcessSettings, RuntimeQuicSettings,
    RuntimeTimeoutSettings, WsTunnelMode,
};

impl Default for RuntimeNetworkSettings {
    fn default() -> Self {
        let ipv6 = TcpListener::bind((Ipv6Addr::LOCALHOST, 0)).is_ok();
        let bind_ip = if ipv6 { IpAddr::V6(Ipv6Addr::UNSPECIFIED) } else { IpAddr::V4(Ipv4Addr::UNSPECIFIED) };
        Self {
            listen: ListenConfig {
                listen_ip: IpAddr::V4(Ipv4Addr::LOCALHOST),
                listen_port: 1080,
                bind_ip,
                auth_token: None,
                unix_path: None,
            },
            resolve: true,
            remote_dns_upstream: None,
            ipv6,
            udp: true,
            max_open: 512,
            buffer_size: 16_384,
            transparent: false,
            http_connect: false,
            mixed: false,
            shadowsocks: false,
            delay_conn: false,
            tfo: false,
            default_ttl: 0,
            custom_ttl: false,
        }
    }
}

impl Default for RuntimeTimeoutSettings {
    fn default() -> Self {
        Self {
            await_interval: 10,
            connect_timeout_ms: 10_000,
            freeze_window_ms: 5_000,
            freeze_min_bytes: 512,
            timeout_ms: 0,
            partial_timeout_ms: 0,
            timeout_count_limit: 0,
            timeout_bytes_limit: 0,
            wait_send: false,
            freeze_max_stalls: 3,
        }
    }
}

impl Default for RuntimeAdaptiveSettings {
    fn default() -> Self {
        Self {
            evolution_epsilon_permil: 100,
            auto_level: 0,
            cache_ttl: 0,
            cache_prefix: 0,
            network_scope_key: None,
            ws_tunnel_mode: WsTunnelMode::Off,
            ws_tunnel_fake_sni: None,
            ws_tunnel_allow_insecure_sni: false,
            ws_tunnel_worker_route: None,
            strategy_evolution: false,
            evolution_experiment_ttl_ms: 30_000,
            evolution_decay_half_life_ms: 3_600_000,
            evolution_cooldown_after_failures: 3,
            evolution_cooldown_ms: 300_000,
        }
    }
}

impl Default for RuntimeConfig {
    fn default() -> Self {
        Self {
            network: RuntimeNetworkSettings::default(),
            timeouts: RuntimeTimeoutSettings::default(),
            process: RuntimeProcessSettings::default(),
            quic: RuntimeQuicSettings::default(),
            adaptive: RuntimeAdaptiveSettings::default(),
            host_autolearn: HostAutolearnSettings::default(),
            destination_routing: DestinationRoutingPolicy::default(),
            awg_dns_servers: Vec::new(),
            groups: vec![DesyncGroup::new(0)],
            max_route_retries: 8,
        }
    }
}

impl Default for RuntimeQuicSettings {
    fn default() -> Self {
        Self { initial_mode: QuicInitialMode::RouteAndCache, support_v1: true, support_v2: true }
    }
}

impl Default for HostAutolearnSettings {
    fn default() -> Self {
        Self {
            enabled: false,
            penalty_ttl_secs: HOST_AUTOLEARN_DEFAULT_PENALTY_TTL_SECS,
            max_hosts: HOST_AUTOLEARN_DEFAULT_MAX_HOSTS,
            store_path: None,
            warmup_probe_enabled: true,
            network_reprobe_enabled: true,
        }
    }
}
