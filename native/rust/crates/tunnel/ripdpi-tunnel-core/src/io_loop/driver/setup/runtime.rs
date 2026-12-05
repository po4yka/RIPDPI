use std::io;
use std::net::IpAddr;
use std::sync::Arc;
use std::time::Duration;

use ripdpi_tunnel_config::Config;
use ripdpi_tunnel_intercept::egress::{RawTunPacketInjector, TunEgressInterceptor};
use ripdpi_tunnel_intercept::ingress::{RawSynAckPacketInjector, SynAckStrategy, TunIngressInterceptor};

use crate::dns::SplitDnsPolicy;
use crate::session::{Auth, ProxyUpstream};
use crate::uid_policy::UidFlowPolicy;

use crate::io_loop::dns_intercept::MapDnsRuntime;
use crate::io_loop::driver::state::LoopRuntime;

pub(super) fn build_loop_runtime(
    config: &Config,
    proxy_sockaddr: ProxyUpstream,
    auth: Auth,
    mapdns_runtime: Option<MapDnsRuntime>,
    split_dns_policy: Option<Arc<SplitDnsPolicy>>,
) -> io::Result<LoopRuntime> {
    let mapdns_classify = mapdns_runtime.map(|value| {
        (
            match value.intercept_addr.ip() {
                IpAddr::V4(v4) => u32::from(v4),
                IpAddr::V6(_) => unreachable!("mapdns runtime only supports IPv4"),
            },
            u32::MAX,
            value.intercept_port,
        )
    });
    let policy_uids = config.misc.uid_policy_uids.iter().copied().collect();
    let uid_policy = match config.misc.uid_policy_mode.as_str() {
        "allowlist" => UidFlowPolicy::enforcing(policy_uids),
        "denylist" => UidFlowPolicy::denying(policy_uids),
        _ => UidFlowPolicy::disarmed(),
    };
    Ok(LoopRuntime {
        proxy_sockaddr,
        auth,
        mapdns_runtime,
        mapdns_classify,
        split_dns_policy,
        filter_injected_resets: config.misc.filter_injected_resets,
        webrtc_protection_enabled: config.misc.webrtc_protection_enabled,
        uid_policy,
        uid_policy_allow_icmp: config.misc.uid_policy_allow_icmp,
        udp_error_originator: crate::io_loop::udp_assoc::UdpErrorOriginator::new(&config.tunnel),
        tun_ingress_interceptor: TunIngressInterceptor::new(
            SynAckStrategy::from_yaml(config.misc.strategy_chain_yaml.as_deref()),
            RawSynAckPacketInjector::new(config.misc.protect_path.clone()),
        ),
        // Jail the egress `lua`-step `script_paths` to the app's absolute `<filesDir>/lua` dir when supplied, not `"."` (ill-defined Android CWD).
        tun_egress_interceptor: Box::new(TunEgressInterceptor::new_with_lua_owner(
            config.misc.strategy_chain_yaml.as_deref(),
            config.misc.lua_script_base_dir.as_deref().map_or(std::path::Path::new("."), std::path::Path::new),
            config.misc.lua_socket_owned,
            RawTunPacketInjector::new(config.misc.protect_path.clone()),
        )?),
        udp_idle_timeout: Duration::from_millis(u64::from(config.misc.udp_read_write_timeout)),
        tcp_buffer_size: config.misc.tcp_buffer_size as usize,
        tcp_connect_timeout: Duration::from_millis(u64::from(config.misc.connect_timeout)),
        tcp_read_write_timeout: Duration::from_millis(u64::from(config.misc.tcp_read_write_timeout)),
        protect_path: config.misc.protect_path.clone(),
    })
}
