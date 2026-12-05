use std::cmp::Reverse;
use std::collections::{BinaryHeap, HashMap, HashSet};
use std::net::SocketAddr;
use std::sync::Arc;
use std::time::{Duration, Instant};

use ripdpi_flow_app_attribution::{FlowRegistrationId, FlowResolveRequest, FlowUidLookup};
use ripdpi_packets::QuicClientHelloTracker;

use crate::Stats;
use crate::dns::DnsCache;

use super::association_state::{ActivityClock, UdpAssociation};

/// Default maximum number of concurrent UDP associations.
const DEFAULT_MAX_UDP_ASSOCIATIONS: usize = 512;
pub(in crate::io_loop::udp_assoc) const UDP_EVICTION_HEAP_CAPACITY: usize = DEFAULT_MAX_UDP_ASSOCIATIONS * 4;

/// Eviction priority entry for UDP associations.
///
/// Orders by `last_activity_epoch` (oldest first = smallest = evicted first).
#[derive(Debug, Eq, PartialEq, Ord, PartialOrd)]
pub(in crate::io_loop::udp_assoc) struct UdpEvictionEntry {
    pub last_activity_epoch: u64,
    pub association_id: u64,
    pub activity_generation: u64,
    pub addr: SocketAddr,
}

#[derive(Clone, PartialEq, Eq, Hash)]
pub(in crate::io_loop) struct UdpAssociationKey {
    pub(in crate::io_loop::udp_assoc) src: SocketAddr,
    pub(in crate::io_loop::udp_assoc) app_scope: Option<Arc<str>>,
    owner_uid: Option<u32>,
}

impl UdpAssociationKey {
    pub(in crate::io_loop::udp_assoc) fn for_registration(src: SocketAddr, id: &FlowRegistrationId) -> Self {
        let app_scope = ripdpi_flow_app_attribution::lookup_registered_app_scope(id);
        let owner_uid = if app_scope.is_none() {
            match ripdpi_flow_app_attribution::lookup_registered_flow_uid(id) {
                FlowUidLookup::Resolved(uid) => uid,
                FlowUidLookup::Missing | FlowUidLookup::Pending => None,
            }
        } else {
            None
        };
        Self { src, app_scope, owner_uid }
    }
}

impl From<SocketAddr> for UdpAssociationKey {
    fn from(src: SocketAddr) -> Self {
        Self { src, app_scope: None, owner_uid: None }
    }
}

impl From<&SocketAddr> for UdpAssociationKey {
    fn from(src: &SocketAddr) -> Self {
        Self::from(*src)
    }
}

impl From<&UdpAssociationKey> for UdpAssociationKey {
    fn from(key: &UdpAssociationKey) -> Self {
        key.clone()
    }
}

/// Owner-scoped transports and their bounded source, worker and destination indexes.
pub(in crate::io_loop) struct UdpAssociations {
    quic_hellos: QuicClientHelloTracker<FlowRegistrationId>,
    eviction_heap: BinaryHeap<Reverse<UdpEvictionEntry>>,
    entries: HashMap<UdpAssociationKey, UdpAssociation>,
    by_id: HashMap<u64, UdpAssociationKey>,
    source_counts: HashMap<SocketAddr, usize>,
    destinations: HashMap<FlowResolveRequest, (FlowRegistrationId, u64)>,
}

impl UdpAssociations {
    pub(in crate::io_loop) fn new() -> Self {
        Self {
            quic_hellos: QuicClientHelloTracker::default(),
            eviction_heap: BinaryHeap::with_capacity(UDP_EVICTION_HEAP_CAPACITY),
            entries: HashMap::new(),
            by_id: HashMap::new(),
            source_counts: HashMap::new(),
            destinations: HashMap::new(),
        }
    }

    #[cfg(test)]
    pub(in crate::io_loop) fn len(&self) -> usize {
        self.entries.len()
    }

    #[cfg(test)]
    pub(in crate::io_loop) fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }

    pub(in crate::io_loop) fn contains_key(&self, src: &SocketAddr) -> bool {
        self.source_counts.contains_key(src)
    }

    pub(in crate::io_loop::udp_assoc) fn get(&self, key: impl Into<UdpAssociationKey>) -> Option<&UdpAssociation> {
        self.entries.get(&key.into())
    }

    pub(in crate::io_loop::udp_assoc) fn get_mut(
        &mut self,
        key: impl Into<UdpAssociationKey>,
    ) -> Option<&mut UdpAssociation> {
        self.entries.get_mut(&key.into())
    }

    pub(in crate::io_loop::udp_assoc) fn key_by_id(&self, id: u64) -> Option<&UdpAssociationKey> {
        self.by_id.get(&id)
    }

    pub(in crate::io_loop::udp_assoc) fn get_by_id(&self, id: u64) -> Option<&UdpAssociation> {
        self.entries.get(self.by_id.get(&id)?)
    }

    pub(in crate::io_loop::udp_assoc) fn get_by_id_mut(&mut self, id: u64) -> Option<&mut UdpAssociation> {
        self.entries.get_mut(self.by_id.get(&id)?)
    }

    pub(in crate::io_loop::udp_assoc) fn registration_for(
        &self,
        request: &FlowResolveRequest,
    ) -> Option<(FlowRegistrationId, &UdpAssociationKey)> {
        let (registration, id) = self.destinations.get(request)?;
        Some((*registration, self.by_id.get(id)?))
    }

    pub(in crate::io_loop) fn get_registration_mut(
        &mut self,
        registration: &FlowRegistrationId,
    ) -> Option<&mut UdpAssociation> {
        let (current, id) = *self.destinations.get(&registration.request())?;
        if current != *registration {
            return None;
        }
        self.get_by_id_mut(id)
    }

    #[cfg(test)]
    pub(in crate::io_loop) fn test_destination_snapshot(
        &self,
        registration: &FlowRegistrationId,
    ) -> Option<(u64, Arc<super::association_state::UdpDestination>)> {
        let (current, id) = *self.destinations.get(&registration.request())?;
        if current != *registration {
            return None;
        }
        let destination = self.get_by_id(id)?.destinations.get(&registration.request().remote)?;
        Some((id, Arc::clone(destination)))
    }

    pub(in crate::io_loop::udp_assoc) fn owns_registration(&self, registration: &FlowRegistrationId) -> bool {
        self.destinations
            .get(&registration.request())
            .is_some_and(|(current, id)| current == registration && self.by_id.contains_key(id))
    }

    pub(in crate::io_loop::udp_assoc) fn record_destination(
        &mut self,
        key: &UdpAssociationKey,
        registration: FlowRegistrationId,
    ) {
        if let Some(association) = self.entries.get(key) {
            self.destinations.insert(registration.request(), (registration, association.id));
        }
    }

    pub(in crate::io_loop::udp_assoc) fn forget_destination(
        &mut self,
        request: &FlowResolveRequest,
        association_id: u64,
    ) {
        if self.destinations.get(request).is_some_and(|(_, id)| *id == association_id) {
            self.destinations.remove(request);
            self.quic_hellos.retain_flows(|id| id.request() != *request);
        }
    }

    pub(in crate::io_loop::udp_assoc) fn insert(
        &mut self,
        key: impl Into<UdpAssociationKey>,
        association: UdpAssociation,
    ) -> Option<UdpAssociation> {
        let key = key.into();
        let previous = self.remove(&key);
        self.by_id.insert(association.id, key.clone());
        *self.source_counts.entry(key.src).or_default() += 1;
        for (request, registration) in &association.attribution_ids {
            if association.destinations.contains_key(&request.remote) {
                self.destinations.insert(*request, (*registration, association.id));
            }
        }
        self.entries.insert(key, association);
        previous
    }

    pub(in crate::io_loop::udp_assoc) fn remove(
        &mut self,
        key: impl Into<UdpAssociationKey>,
    ) -> Option<UdpAssociation> {
        let key = key.into();
        let association = self.entries.remove(&key)?;
        if self.by_id.get(&association.id) == Some(&key) {
            self.by_id.remove(&association.id);
        }
        if let Some(count) = self.source_counts.get_mut(&key.src) {
            *count -= 1;
            if *count == 0 {
                self.source_counts.remove(&key.src);
            }
        }
        for &remote in association.destinations.keys() {
            self.forget_destination(&FlowResolveRequest { protocol: 17, local: key.src, remote }, association.id);
        }
        Some(association)
    }

    pub(in crate::io_loop::udp_assoc) fn record_activity(&mut self, key: impl Into<UdpAssociationKey>) {
        let key = key.into();
        if self.eviction_heap.len() >= UDP_EVICTION_HEAP_CAPACITY {
            self.rebuild_eviction_heap();
        }
        let Some(association) = self.entries.get_mut(&key) else {
            return;
        };
        association.last_activity.touch();
        association.activity_generation = association.activity_generation.wrapping_add(1);
        debug_assert!(self.eviction_heap.len() < UDP_EVICTION_HEAP_CAPACITY);
        self.eviction_heap.push(Reverse(eviction_entry(key.src, association)));
    }

    fn rebuild_eviction_heap(&mut self) {
        self.eviction_heap.clear();
        for (key, association) in &self.entries {
            self.eviction_heap.push(Reverse(eviction_entry(key.src, association)));
        }
    }

    /// Evict the least-recently-active live UDP association when the map is full.
    pub(in crate::io_loop::udp_assoc) fn evict_if_over_capacity(
        &mut self,
        dns_cache: &mut Option<DnsCache>,
        closed_sources: &mut Vec<SocketAddr>,
    ) {
        self.evict_if_at_capacity(dns_cache, closed_sources, DEFAULT_MAX_UDP_ASSOCIATIONS);
    }

    pub(in crate::io_loop::udp_assoc) fn evict_if_at_capacity(
        &mut self,
        dns_cache: &mut Option<DnsCache>,
        closed_sources: &mut Vec<SocketAddr>,
        capacity: usize,
    ) {
        if self.entries.len() < capacity {
            return;
        }
        while let Some(Reverse(entry)) = self.eviction_heap.pop() {
            let is_current = self.get_by_id(entry.association_id).is_some_and(|association| {
                association.id == entry.association_id && association.activity_generation == entry.activity_generation
            });
            if is_current {
                if let Some(key) = self.key_by_id(entry.association_id).cloned() {
                    self.retire(key, dns_cache, closed_sources);
                }
                return;
            }
        }

        if let Some(key) = self
            .entries
            .iter()
            .min_by_key(|(_, association)| association.last_activity.last())
            .map(|(key, _)| key.clone())
        {
            self.retire(key, dns_cache, closed_sources);
        }
    }

    pub(in crate::io_loop::udp_assoc) fn retire(
        &mut self,
        key: impl Into<UdpAssociationKey>,
        dns_cache: &mut Option<DnsCache>,
        closed_sources: &mut Vec<SocketAddr>,
    ) {
        let key = key.into();
        if let Some(association) = self.remove(&key) {
            if !self.contains_key(&key.src) {
                closed_sources.push(key.src);
            }
            release(association, dns_cache);
        }
    }

    pub(in crate::io_loop) fn take_tasks(
        &mut self,
        dns_cache: &mut Option<DnsCache>,
    ) -> Vec<tokio::task::JoinHandle<()>> {
        self.by_id.clear();
        self.source_counts.clear();
        self.destinations.clear();
        self.quic_hellos.retain_flows(|_| false);
        self.eviction_heap.clear();
        self.entries.drain().map(|(_key, association)| release(association, dns_cache)).collect()
    }

    pub(in crate::io_loop) fn expire_destinations(&mut self, cache: &mut Option<DnsCache>, idle_timeout: Duration) {
        self.quic_hellos.expire(Instant::now());
        self.expire_destinations_at(cache, idle_timeout, ActivityClock::now());
    }

    pub(in crate::io_loop::udp_assoc) fn expire_destinations_at(
        &mut self,
        cache: &mut Option<DnsCache>,
        idle_timeout: Duration,
        now: u64,
    ) {
        let mut expired = Vec::new();
        for (key, association) in &mut self.entries {
            let id = association.id;
            expired.extend(
                expire_idle_destinations(key.src, association, cache, idle_timeout, now)
                    .into_iter()
                    .map(|request| (request, id)),
            );
        }
        for (request, id) in expired {
            self.forget_destination(&request, id);
        }
    }

    pub(in crate::io_loop::udp_assoc) fn expire_source_destinations_at(
        &mut self,
        key: &UdpAssociationKey,
        cache: &mut Option<DnsCache>,
        idle_timeout: Duration,
        now: u64,
    ) {
        let Some(association) = self.entries.get_mut(key) else {
            return;
        };
        let association_id = association.id;
        for request in expire_idle_destinations(key.src, association, cache, idle_timeout, now) {
            self.forget_destination(&request, association_id);
        }
    }

    pub(in crate::io_loop::udp_assoc) fn record_quic_hello(
        &mut self,
        registration: FlowRegistrationId,
        stats: &Stats,
        payload: &[u8],
    ) {
        if let Some(hello) = self.quic_hellos.observe(registration, payload, Instant::now())
            && let Ok(host) = std::str::from_utf8(hello.host())
            && !host.is_empty()
        {
            stats.dns.record_last_host(Some(host));
        }
    }

    #[cfg(test)]
    pub(in crate::io_loop::udp_assoc) fn eviction_heap(&mut self) -> &mut BinaryHeap<Reverse<UdpEvictionEntry>> {
        &mut self.eviction_heap
    }

    #[cfg(test)]
    pub(in crate::io_loop) fn get_source(&self, src: &SocketAddr) -> Option<&UdpAssociation> {
        assert!(self.source_counts.get(src).copied().unwrap_or_default() <= 1, "source fixture has multiple owners");
        self.entries.iter().find_map(|(key, association)| (key.src == *src).then_some(association))
    }

    #[cfg(test)]
    pub(in crate::io_loop::udp_assoc) fn values(&self) -> impl Iterator<Item = &UdpAssociation> {
        self.entries.values()
    }

    #[cfg(test)]
    pub(in crate::io_loop::udp_assoc) fn destination_count(&self) -> usize {
        self.destinations.len()
    }
}

fn eviction_entry(addr: SocketAddr, association: &UdpAssociation) -> UdpEvictionEntry {
    UdpEvictionEntry {
        last_activity_epoch: association.last_activity.last(),
        association_id: association.id,
        activity_generation: association.activity_generation,
        addr,
    }
}

fn release(association: UdpAssociation, dns_cache: &mut Option<DnsCache>) -> tokio::task::JoinHandle<()> {
    association.cancel.cancel();
    for destination in association.destinations.values() {
        destination.retire();
    }
    if let Some(cache) = dns_cache.as_mut() {
        for ip in association.leased_synthetic_ips {
            cache.unpin(ip);
        }
    }
    for (_request, registration_id) in association.attribution_ids {
        ripdpi_flow_app_attribution::evict_flow_if_current(registration_id);
    }
    association.worker
}

fn expire_idle_destinations(
    src: SocketAddr,
    association: &mut UdpAssociation,
    cache: &mut Option<DnsCache>,
    idle_timeout: Duration,
    now: u64,
) -> Vec<FlowResolveRequest> {
    let mut expired = Vec::new();
    let mut retired_ips = HashSet::new();
    let attribution_ids = &mut association.attribution_ids;
    association.destinations.retain(|&dst, destination| {
        if destination.is_live() && !destination.is_idle_at(idle_timeout, now) {
            return true;
        }
        destination.retire();
        if let Some(ip) = destination.synthetic_ip {
            retired_ips.insert(ip);
        }
        let request = FlowResolveRequest { protocol: 17, local: src, remote: dst };
        expired.push(request);
        if let Some(registration_id) = attribution_ids.pop(&request) {
            ripdpi_flow_app_attribution::evict_flow_if_current(registration_id);
        }
        false
    });
    for destination in association.destinations.values() {
        if let Some(ip) = destination.synthetic_ip {
            retired_ips.remove(&ip);
        }
    }
    for ip in retired_ips {
        if association.leased_synthetic_ips.remove(&ip)
            && let Some(cache) = cache.as_mut()
        {
            cache.unpin(ip);
        }
    }
    expired
}

#[cfg(test)]
impl<const N: usize> From<[(SocketAddr, UdpAssociation); N]> for UdpAssociations {
    fn from(entries: [(SocketAddr, UdpAssociation); N]) -> Self {
        let mut result = Self::new();
        for (src, association) in entries {
            result.insert(src, association);
        }
        result
    }
}

#[cfg(test)]
impl std::ops::Index<&SocketAddr> for UdpAssociations {
    type Output = UdpAssociation;
    fn index(&self, src: &SocketAddr) -> &Self::Output {
        self.get_source(src).expect("source association exists")
    }
}
