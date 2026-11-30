//! Runtime-adaptation — tier-3 privileged platform primitives.
//!
//! Raw IP packet emission, SYN-hide TCP, and ICMP-wrapped UDP send/receive.
//! Each entry point dispatches through the registered root helper first and
//! otherwise falls back to `ripdpi-privileged-ops` on Linux/Android (or
//! `Unsupported` elsewhere). Surfaced through the `experimental` facade.

use std::io;
use std::net::SocketAddr;

#[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
use std::net::IpAddr;
#[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
use std::os::fd::{AsFd, AsRawFd, BorrowedFd, OwnedFd};

pub use ripdpi_privileged_ops::{
    IcmpWrappedUdpRecvFilter, IcmpWrappedUdpRole, IcmpWrappedUdpSpec, ReceivedIcmpWrappedUdp, SynHideMarkerKind,
    SynHideTcpSpec,
};

#[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
use super::{root_helper, root_helper_client::RootHelperClient};

#[cfg_attr(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))), allow(dead_code))]
pub fn send_syn_hide_tcp(spec: SynHideTcpSpec, protect_path: Option<&str>) -> io::Result<()> {
    #[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
    {
        RawSendRoute::new(protect_path).send(
            |helper, route| {
                let (source, required) = route.prepare_source(spec.target.ip())?;
                helper.send_syn_hide_tcp(spec, source.as_fd(), required)
            },
            |route| ripdpi_privileged_ops::send_syn_hide_tcp(spec, |fd| route.protect(fd)),
        )
    }

    #[cfg(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))))]
    {
        let _ = (spec, protect_path);
        Err(io::Error::new(io::ErrorKind::Unsupported, "operation is unavailable on this build or platform"))
    }
}

#[cfg_attr(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))), allow(dead_code))]
pub fn send_icmp_wrapped_udp(spec: &IcmpWrappedUdpSpec, protect_path: Option<&str>) -> io::Result<()> {
    #[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
    {
        RawSendRoute::new(protect_path).send(
            |helper, route| {
                let (source, required) = route.prepare_source(spec.peer.ip())?;
                helper.send_icmp_wrapped_udp(spec, source.as_fd(), required)
            },
            |route| ripdpi_privileged_ops::send_icmp_wrapped_udp(spec, |fd| route.protect(fd)),
        )
    }

    #[cfg(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))))]
    {
        let _ = (spec, protect_path);
        Err(io::Error::new(io::ErrorKind::Unsupported, "operation is unavailable on this build or platform"))
    }
}

#[cfg_attr(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))), allow(dead_code))]
pub fn recv_icmp_wrapped_udp(
    filter: IcmpWrappedUdpRecvFilter,
    protect_path: Option<&str>,
) -> io::Result<ReceivedIcmpWrappedUdp> {
    #[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
    {
        if let Some(result) = root_helper::with_reachable_root_helper(|helper| helper.recv_icmp_wrapped_udp(filter)) {
            return result;
        }
        ripdpi_privileged_ops::recv_icmp_wrapped_udp(filter, protect_path)
    }

    #[cfg(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))))]
    {
        let _ = (filter, protect_path);
        Err(io::Error::new(io::ErrorKind::Unsupported, "operation is unavailable on this build or platform"))
    }
}

#[cfg_attr(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))), allow(dead_code))]
pub fn send_raw_ip_packet(target: SocketAddr, packet: &[u8], protect_path: Option<&str>) -> io::Result<()> {
    #[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
    {
        RawSendRoute::new(protect_path).send(
            |helper, route| helper.send_raw_ip_packet(target, packet, || route.prepare_source(target.ip())),
            |route| ripdpi_privileged_ops::send_raw_ip_packet(target, packet, |fd| route.protect(fd)),
        )
    }

    #[cfg(not(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android"))))]
    {
        let _ = (target, packet, protect_path);
        Err(io::Error::new(io::ErrorKind::Unsupported, "operation is unavailable on this build or platform"))
    }
}

#[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
struct RawSendRoute<'a> {
    protect_path: Option<&'a str>,
    callback_required: bool,
}

#[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
impl<'a> RawSendRoute<'a> {
    fn new(protect_path: Option<&'a str>) -> Self {
        Self { protect_path, callback_required: crate::protect::has_protect_callback() }
    }

    fn protect(&self, fd: BorrowedFd<'_>) -> io::Result<()> {
        if self.callback_required && self.protect_path.is_none() {
            crate::protect::protect_socket_via_callback(fd.as_raw_fd())
        } else {
            crate::vpn_protect::protect_socket(&fd, self.protect_path)
        }
    }

    fn prepare_source(&self, target: IpAddr) -> io::Result<(OwnedFd, bool)> {
        use nix::sys::socket::{AddressFamily, SockFlag, SockType, socket};

        let family = if target.is_ipv4() { AddressFamily::Inet } else { AddressFamily::Inet6 };
        let source = socket(family, SockType::Datagram, SockFlag::SOCK_CLOEXEC, None)?;
        self.protect(source.as_fd())?;
        Ok((source, self.callback_required || self.protect_path.is_some()))
    }

    fn send(
        self,
        send_helper: impl FnOnce(&RootHelperClient, &Self) -> io::Result<()>,
        send_local: impl FnOnce(Self) -> io::Result<()>,
    ) -> io::Result<()> {
        if let Some(result) = root_helper::with_reachable_root_helper(|helper| send_helper(helper, &self)) {
            return result;
        }
        send_local(self)
    }
}
