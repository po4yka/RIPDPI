#[cfg(test)]
use crate::dns::DnsCache;
use crate::io_loop::task_shutdown::{TASK_SHUTDOWN_GRACE, drain_tasks};
#[cfg(test)]
use crate::io_loop::udp_assoc::UdpAssociations;

/// # Cancel safety:
/// cancel-safe: the drain puts unfinished tasks behind an abort-on-drop guard before awaiting.
pub(in crate::io_loop) async fn drain_udp_association_tasks(tasks: Vec<tokio::task::JoinHandle<()>>) {
    drain_tasks(tasks, TASK_SHUTDOWN_GRACE).await;
}

#[cfg(test)]
/// # Cancel safety:
/// cancel-safe: indexes and leases are released synchronously; the drain aborts unfinished workers on drop.
pub(in crate::io_loop) async fn shutdown_udp_associations(
    udp_associations: &mut UdpAssociations,
    dns_cache: &mut Option<DnsCache>,
) {
    let tasks = udp_associations.take_tasks(dns_cache);
    drain_udp_association_tasks(tasks).await;
}
