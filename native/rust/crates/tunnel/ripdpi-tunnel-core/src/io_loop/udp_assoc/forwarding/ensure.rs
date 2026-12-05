use crate::io_loop::udp_assoc::UdpAssociations;
use std::net::SocketAddr;
use std::time::Duration;

use tokio_util::sync::CancellationToken;

use crate::dns::DnsCache;
use crate::session::udp::UdpMemoryBudget;
use crate::session::{Auth, ProxyUpstream};

use super::super::event_handling::UdpEvent;
use super::super::registry::UdpAssociationKey;
use super::allocation::alloc_association;

#[allow(clippy::too_many_arguments)]
pub(super) fn ensure_udp_association(
    associations: &mut UdpAssociations,
    memory_budget: &UdpMemoryBudget,
    next_id: &mut u64,
    proxy_addr: &ProxyUpstream,
    auth: &Auth,
    key: &UdpAssociationKey,
    resolved_dst: SocketAddr,
    dns_cache: &mut Option<DnsCache>,
    closed_sources: &mut Vec<SocketAddr>,
    idle_timeout: Duration,
    connect_timeout: Duration,
    protect_path: Option<&str>,
    cancel: &CancellationToken,
    udp_tx: &tokio::sync::mpsc::Sender<UdpEvent>,
) {
    if associations.get(key).is_some() {
        return;
    }

    let src = key.src;
    associations.evict_if_over_capacity(dns_cache, closed_sources);
    let association = alloc_association(
        next_id,
        memory_budget,
        proxy_addr,
        auth.with_app_scope(proxy_addr, key.app_scope.as_deref()),
        src,
        resolved_dst,
        idle_timeout,
        connect_timeout,
        protect_path,
        cancel,
        udp_tx,
    );
    associations.insert(key, association);
    associations.record_activity(key);
}
