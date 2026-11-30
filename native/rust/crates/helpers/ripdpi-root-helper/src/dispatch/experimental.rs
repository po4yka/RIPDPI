use std::os::fd::{AsFd, BorrowedFd, FromRawFd, OwnedFd, RawFd};

use ripdpi_privileged_ops::{IcmpWrappedUdpRecvFilter, IcmpWrappedUdpSpec, SynHideTcpSpec};
use ripdpi_root_helper_protocol::{HelperRequest, HelperResponse, RawIpPacketParams, RoutedSendParams};

use crate::dispatch::{DispatchOutcome, decode_params, require_fd};
use crate::handlers;

pub(crate) fn dispatch_send_syn_hide_tcp(request: &HelperRequest, received_fd: Option<RawFd>) -> DispatchOutcome {
    dispatch_routed::<SynHideTcpSpec>(request, received_fd, handlers::handle_send_syn_hide_tcp)
}

pub(crate) fn dispatch_send_icmp_wrapped_udp(request: &HelperRequest, received_fd: Option<RawFd>) -> DispatchOutcome {
    dispatch_routed::<IcmpWrappedUdpSpec>(request, received_fd, handlers::handle_send_icmp_wrapped_udp)
}

pub(crate) fn dispatch_recv_icmp_wrapped_udp(request: &HelperRequest) -> DispatchOutcome {
    dispatch_without_fd::<IcmpWrappedUdpRecvFilter>(request, handlers::handle_recv_icmp_wrapped_udp)
}

pub(crate) fn dispatch_send_raw_ip_packet(request: &HelperRequest, received_fd: Option<RawFd>) -> DispatchOutcome {
    dispatch_routed::<RawIpPacketParams>(request, received_fd, handlers::handle_send_raw_ip_packet)
}

fn dispatch_routed<T>(
    request: &HelperRequest,
    received_fd: Option<RawFd>,
    handler: fn(T, BorrowedFd<'_>, bool) -> (HelperResponse, Option<RawFd>),
) -> DispatchOutcome
where
    T: serde::de::DeserializeOwned,
{
    let fd = match require_fd(received_fd, "raw send requires a route-source socket") {
        Ok(fd) => fd,
        Err(response) => return DispatchOutcome::command(response, None),
    };
    // SAFETY: dispatch owns the received descriptor and transfers ownership here once.
    let route_source = unsafe { OwnedFd::from_raw_fd(fd) };
    match decode_params::<RoutedSendParams<T>>(request) {
        Ok(params) => {
            let (response, reply_fd) = handler(params.send, route_source.as_fd(), params.require_route_mark);
            DispatchOutcome::command(response, reply_fd)
        }
        Err(response) => DispatchOutcome::command(response, None),
    }
}

fn dispatch_without_fd<T>(
    request: &HelperRequest,
    handler: fn(T) -> (ripdpi_root_helper_protocol::HelperResponse, Option<std::os::fd::RawFd>),
) -> DispatchOutcome
where
    T: serde::de::DeserializeOwned,
{
    match decode_params(request) {
        Ok(params) => {
            let (response, reply_fd) = handler(params);
            DispatchOutcome::command(response, reply_fd)
        }
        Err(response) => DispatchOutcome::command(response, None),
    }
}
