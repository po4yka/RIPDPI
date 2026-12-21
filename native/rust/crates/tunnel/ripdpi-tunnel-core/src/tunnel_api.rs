//! High-level blocking tunnel API consumed by the Rust CLI and JNI layer.
//!
//! Callers supply a raw TUN file descriptor (already opened and owned by the
//! platform — e.g. Android VPN service) and a parsed `Config`.  This module
//! sets up the smoltcp networking stack and delegates to `io_loop_task`.

use ripdpi_packets::ip::parse_cidr;
use std::io;
use std::net::IpAddr;
#[cfg(not(target_os = "ios"))]
use std::os::fd::OwnedFd;
use std::sync::Arc;

use smoltcp::iface::{Config as IfaceConfig, Interface, SocketSet};
use smoltcp::time::Instant;
use smoltcp::wire::{HardwareAddress, IpAddress, IpCidr};
use tokio_util::sync::CancellationToken;

use ripdpi_tunnel_config::Config;

#[cfg(not(target_os = "ios"))]
use crate::device::PacketFd;
use crate::io_loop::io_loop_task_with_ready;
use crate::{ActiveSessions, Stats, TunDevice};

fn parse_tunnel_address(value: &str) -> Option<(IpAddress, u8)> {
    let network = parse_cidr(value, Some((24, 128))).ok()?;
    let prefix = network.prefix_len();
    match network.addr() {
        IpAddr::V4(ip) => {
            let octets = ip.octets();
            Some((IpAddress::v4(octets[0], octets[1], octets[2], octets[3]), prefix))
        }
        IpAddr::V6(ip) => {
            let segments = ip.segments();
            Some((
                IpAddress::v6(
                    segments[0],
                    segments[1],
                    segments[2],
                    segments[3],
                    segments[4],
                    segments[5],
                    segments[6],
                    segments[7],
                ),
                prefix,
            ))
        }
    }
}

/// Start the tunnel with a parsed config and an owned TUN file descriptor.
///
/// This async function runs until `cancel` is triggered or an IO error occurs.
/// On success it returns `Ok(())`.
///
/// # Ownership contract
///
/// `tun_fd` is an `OwnedFd` — the caller transfers exclusive ownership of the
/// kernel file descriptor to this function.  After calling `run_tunnel` the
/// caller MUST NOT close or access the fd in any way; the type system enforces
/// this at compile time.
///
/// The descriptor stays owned by the future before setup. PacketFd then owns
/// it through File and AsyncFd. Setup errors, normal return, and panic unwind
/// drop that owner and close the descriptor exactly once.
///
/// # Cancel safety
///
/// NOT cancel-safe: dropping this future directly, or letting it lose a
/// `select!`/`timeout` race, can lose a packet already removed from the
/// userspace tx queue before an awaited TUN write readiness completes, and can
/// skip supervised TCP session and UDP association shutdown.
///
/// Graceful stop requires calling [`CancellationToken::cancel`] on `cancel` and
/// continuing to poll this future until it returns. Then the io loop observes
/// the token, runs shutdown, and drops `tun_async` exactly once.
#[cfg(not(target_os = "ios"))]
pub async fn run_tunnel(
    config: Arc<Config>,
    tun_fd: OwnedFd,
    cancel: CancellationToken,
    stats: Arc<Stats>,
) -> io::Result<()> {
    run_tunnel_with_ready(config, tun_fd, cancel, stats, || {}).await
}

/// Start the tunnel and invoke `on_ready` after all fallible packet-loop setup
/// has completed, immediately before the loop begins polling the TUN fd.
///
/// The Android adapter uses this barrier to keep the service out of `Connected`
/// during the otherwise invisible window between `VpnService.Builder.establish()`
/// and native packet forwarding readiness. If setup fails, the callback is not
/// invoked and the returned error remains the source of truth.
///
/// # Cancel safety
///
/// NOT cancel-safe: after the readiness barrier, dropping this future directly
/// or letting it lose a `select!`/`timeout` race can lose a packet already
/// removed from the userspace tx queue before an awaited TUN write readiness
/// completes, and can skip supervised TCP session and UDP association
/// shutdown.
///
/// Graceful stop requires calling [`CancellationToken::cancel`] on `cancel` and
/// continuing to poll this future until it returns. Before the readiness
/// barrier, direct future drop only abandons setup and drops `on_ready` without
/// invoking it; after the barrier, the loop observes the token and runs normal
/// shutdown.
#[cfg(not(target_os = "ios"))]
pub async fn run_tunnel_with_ready<F>(
    config: Arc<Config>,
    tun_fd: OwnedFd,
    cancel: CancellationToken,
    stats: Arc<Stats>,
    on_ready: F,
) -> io::Result<()>
where
    F: FnOnce() + Send,
{
    start(
        config,
        || PacketFd::new(tun_fd).map_err(|e| io::Error::other(format!("create async packet device from fd: {e}"))),
        cancel,
        stats,
        on_ready,
    )
    .await
}

/// # Cancel safety:
/// NOT cancel-safe: signal cancellation and await shutdown before releasing the peer.
pub async fn run_packet_tunnel(
    config: Arc<Config>,
    port: impl ripdpi_packet_io::PacketIo,
    cancel: CancellationToken,
    stats: Arc<Stats>,
    on_ready: impl FnOnce() + Send,
) -> io::Result<()> {
    start(config, || Ok(port), cancel, stats, on_ready).await
}

/// # Cancel safety:
/// NOT cancel-safe: the packet loop must retire all sessions.
async fn start<P: ripdpi_packet_io::PacketIo>(
    config: Arc<Config>,
    open: impl FnOnce() -> io::Result<P>,
    cancel: CancellationToken,
    stats: Arc<Stats>,
    on_ready: impl FnOnce() + Send,
) -> io::Result<()> {
    config.validate().map_err(|err| io::Error::new(io::ErrorKind::InvalidInput, err))?;
    let tun_async = open()?;
    let mtu = config.tunnel.mtu as usize;
    let mut device = TunDevice::new(mtu);

    // Initialise the smoltcp interface.  `set_any_ip(true)` makes smoltcp
    // accept packets addressed to any IP — matching the TUN catch-all design.
    let mut iface_cfg = IfaceConfig::new(HardwareAddress::Ip);
    iface_cfg.random_seed = getrandom::u64()
        .map_err(|error| io::Error::other(format!("initialize tunnel TCP sequence entropy: {error}")))?;
    let mut iface = Interface::new(iface_cfg, &mut device, Instant::now());
    iface.set_any_ip(true);

    if let Some(ref ipv4_str) = config.tunnel.ipv4
        && let Some((ip, prefix)) = parse_tunnel_address(ipv4_str)
    {
        iface.update_ip_addrs(|addrs| {
            let _ = addrs.push(IpCidr::new(ip, prefix));
        });
        if let IpAddress::Ipv4(v4) = ip {
            iface
                .routes_mut()
                .add_default_ipv4_route(v4)
                .map_err(|e| io::Error::other(format!("install default IPv4 route for {ipv4_str}: {e}")))?;
        }
    }

    if let Some(ref ipv6_str) = config.tunnel.ipv6
        && let Some((ip, prefix)) = parse_tunnel_address(ipv6_str)
    {
        iface.update_ip_addrs(|addrs| {
            let _ = addrs.push(IpCidr::new(ip, prefix));
        });
        if let IpAddress::Ipv6(v6) = ip {
            iface
                .routes_mut()
                .add_default_ipv6_route(v6)
                .map_err(|e| io::Error::other(format!("install default IPv6 route for {ipv6_str}: {e}")))?;
        }
    }

    let socket_set = SocketSet::new(vec![]);
    let sessions = ActiveSessions::new(config.misc.max_session_count as usize);

    io_loop_task_with_ready(&tun_async, device, iface, socket_set, sessions, config, cancel, stats, None, on_ready)
        .await
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_tunnel_address_supports_ipv4_and_ipv6() {
        let (ipv4, ipv4_prefix) = parse_tunnel_address("10.10.10.10/32").expect("ipv4 address");
        let (ipv6, ipv6_prefix) = parse_tunnel_address("fd00::1/128").expect("ipv6 address");

        assert_eq!(ipv4.to_string(), "10.10.10.10");
        assert_eq!(ipv4_prefix, 32);
        assert_eq!(ipv6.to_string(), "fd00::1");
        assert_eq!(ipv6_prefix, 128);
    }

    #[test]
    fn parse_tunnel_address_defaults_ipv6_prefix_to_host_route() {
        let (ipv6, prefix) = parse_tunnel_address("2001:db8::10").expect("ipv6 address");

        assert_eq!(ipv6.to_string(), "2001:db8::10");
        assert_eq!(prefix, 128);
    }

    #[test]
    fn parse_tunnel_address_defaults_ipv4_prefix_to_lan_route() {
        let (ipv4, prefix) = parse_tunnel_address("10.0.0.7").expect("ipv4 address");

        assert_eq!(ipv4.to_string(), "10.0.0.7");
        assert_eq!(prefix, 24);
    }

    #[test]
    fn parse_tunnel_address_returns_none_for_invalid_ip() {
        for value in [
            "not-an-ip",
            "192.0.2.129/",
            "192.0.2.129/bad",
            "192.0.2.129/33",
            "192.0.2.129/+24",
            "192.0.2.129/024",
            "::1/129",
            "::1/256",
        ] {
            assert!(parse_tunnel_address(value).is_none(), "{value}");
        }
        let (address, prefix) = parse_tunnel_address("192.0.2.129/24").unwrap();
        assert_eq!(address.to_string(), "192.0.2.129");
        assert_eq!(prefix, 24);
    }

    #[test]
    fn any_ip_routes_are_installed_for_configured_tunnel_addresses() {
        let iface_cfg = IfaceConfig::new(HardwareAddress::Ip);
        let mut device = TunDevice::new(1500);
        let mut iface = Interface::new(iface_cfg, &mut device, Instant::now());
        iface.set_any_ip(true);

        let (ipv4, ipv4_prefix) = parse_tunnel_address("10.0.0.2/24").expect("ipv4");
        let (ipv6, ipv6_prefix) = parse_tunnel_address("fd00::1/128").expect("ipv6");

        iface.update_ip_addrs(|addrs| {
            let _ = addrs.push(IpCidr::new(ipv4, ipv4_prefix));
            let _ = addrs.push(IpCidr::new(ipv6, ipv6_prefix));
        });
        iface.routes_mut().add_default_ipv4_route(smoltcp::wire::Ipv4Address::new(10, 0, 0, 2)).expect("ipv4 route");
        iface
            .routes_mut()
            .add_default_ipv6_route(smoltcp::wire::Ipv6Address::new(0xfd00, 0, 0, 0, 0, 0, 0, 1))
            .expect("ipv6 route");

        assert!(iface.any_ip());
        assert_eq!(iface.ipv4_addr(), Some(smoltcp::wire::Ipv4Address::new(10, 0, 0, 2)));
        assert_eq!(iface.ipv6_addr(), Some(smoltcp::wire::Ipv6Address::new(0xfd00, 0, 0, 0, 0, 0, 0, 1)));
    }
}
pub mod direct_dns_binding {
    pub use crate::dns::{
        DirectDnsBinderGeneration, DirectDnsSocketBinder, register_direct_dns_socket_binder,
        unregister_direct_dns_socket_binder_if,
    };
}
