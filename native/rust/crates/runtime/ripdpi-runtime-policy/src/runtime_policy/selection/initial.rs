use std::net::SocketAddr;

use ripdpi_config::{DesyncGroup, RuntimeConfig};

use crate::runtime_policy::autolearn::normalize_learned_host;
use crate::runtime_policy::matching::{group_matches_with_geo, matches_observed_quic};
use crate::runtime_policy::selection::host_preference::select_host_route;
use crate::runtime_policy::{ConnectionRoute, GeoMatcher, RuntimePolicy, TransportProtocol};

impl RuntimePolicy {
    pub fn select_initial(
        &mut self,
        dest: SocketAddr,
        payload: Option<&[u8]>,
        host: Option<&str>,
        allow_unknown_payload: bool,
        transport: TransportProtocol,
        config: &RuntimeConfig,
    ) -> Option<ConnectionRoute> {
        self.select_initial_with_geo(dest, payload, host, allow_unknown_payload, transport, config, None)
    }

    pub fn select_initial_with_geo(
        &mut self,
        dest: SocketAddr,
        payload: Option<&[u8]>,
        host: Option<&str>,
        allow_unknown_payload: bool,
        transport: TransportProtocol,
        config: &RuntimeConfig,
        geo: Option<&dyn GeoMatcher>,
    ) -> Option<ConnectionRoute> {
        let normalized = host.filter(|_| transport == TransportProtocol::Tcp).and_then(normalize_learned_host);
        if let Some(normalized_host) = normalized.as_deref()
            && let Some(route) =
                select_host_route(self, config, normalized_host, dest, payload, allow_unknown_payload, transport, geo)
        {
            return Some(route);
        }
        self.select_initial_matching(config, dest, normalized.is_none(), |group| {
            group_matches_with_geo(config, group, dest, payload, allow_unknown_payload, transport, geo)
        })
    }

    pub fn select_recheck_group(
        &mut self,
        config: &RuntimeConfig,
        dest: SocketAddr,
        payload: &[u8],
        geo: Option<&dyn GeoMatcher>,
    ) -> Option<usize> {
        self.select_initial_matching(config, dest, false, |group| {
            group_matches_with_geo(config, group, dest, Some(payload), false, TransportProtocol::Tcp, geo)
        })
        .map(|route| route.group_index)
    }

    pub fn select_quic_initial_with_host(
        &mut self,
        config: &RuntimeConfig,
        dest: SocketAddr,
        sni: &str,
        geo: Option<&dyn GeoMatcher>,
    ) -> Option<ConnectionRoute> {
        self.select_initial_matching(config, dest, true, |group| matches_observed_quic(group, dest, sni, geo))
    }

    fn select_initial_matching(
        &mut self,
        config: &RuntimeConfig,
        dest: SocketAddr,
        use_cache: bool,
        matches: impl Fn(&DesyncGroup) -> bool,
    ) -> Option<ConnectionRoute> {
        if use_cache && let Some(route) = self.lookup_and_prune(config, dest) {
            let group = config.groups.get(route.group_index)?;
            if matches(group) {
                return Some(route);
            }
        }

        let mut attempted_mask = 0u64;
        for &idx in self.ordered_indices() {
            let group = config.groups.get(idx)?;
            if self.detect_for(config, idx) != 0 {
                continue;
            }
            if matches(group) {
                return Some(ConnectionRoute { group_index: idx, attempted_mask, route_advances: 0 });
            }
            attempted_mask |= group.bit;
        }
        None
    }
}
