use std::net::SocketAddr;
use std::sync::Arc;

use ripdpi_config::{DesyncGroup, RuntimeConfig};
use ripdpi_runtime_decision_ports::policy_ports::TransportProtocol;
use ripdpi_runtime_services::GeoMatcher;

pub fn selected_desync_group(config: &RuntimeConfig, group_index: usize) -> Option<&DesyncGroup> {
    config.groups.get(group_index)
}

pub fn route_requires_delay_payload(config: &RuntimeConfig, group_index: usize) -> Option<bool> {
    selected_desync_group(config, group_index).map(ripdpi_runtime_services::decision_helpers::group_requires_payload)
}

pub fn route_matches_transport_payload(
    config: &RuntimeConfig,
    group_index: usize,
    target: SocketAddr,
    payload: &[u8],
    transport: TransportProtocol,
) -> bool {
    ripdpi_runtime_services::decision_helpers::route_matches_payload(config, group_index, target, payload, transport)
}

#[derive(Clone)]
pub struct RoutePayloadMatcher {
    config: RuntimeConfig,
    geo: Option<Arc<dyn GeoMatcher + Send + Sync>>,
}

pub fn route_payload_matcher(config: &RuntimeConfig) -> RoutePayloadMatcher {
    route_payload_matcher_with_geo(config, None)
}

pub fn route_payload_matcher_with_geo(
    config: &RuntimeConfig,
    geo: Option<Arc<dyn GeoMatcher + Send + Sync>>,
) -> RoutePayloadMatcher {
    RoutePayloadMatcher { config: config.clone(), geo }
}

pub fn route_matches_transport_payload_with(
    matcher: &RoutePayloadMatcher,
    group_index: usize,
    target: SocketAddr,
    payload: &[u8],
    transport: TransportProtocol,
) -> bool {
    ripdpi_runtime_services::decision_helpers::route_matches_payload_with_geo(
        &matcher.config,
        group_index,
        target,
        payload,
        transport,
        matcher.geo.as_deref().map(|geo| geo as &dyn GeoMatcher),
    )
}

pub fn route_requires_delay_payload_with(matcher: &RoutePayloadMatcher, group_index: usize) -> Option<bool> {
    route_requires_delay_payload(&matcher.config, group_index)
}

pub fn delayed_route_matches_payload(
    config: &RuntimeConfig,
    group_index: usize,
    target: SocketAddr,
    payload: &[u8],
    host_hint: Option<&str>,
) -> bool {
    ripdpi_runtime_services::decision_helpers::delayed_tcp_route_matches(
        config,
        group_index,
        target,
        payload,
        host_hint,
        None,
    )
}

pub fn delayed_route_matches_payload_with(
    matcher: &RoutePayloadMatcher,
    group_index: usize,
    target: SocketAddr,
    payload: &[u8],
    host_hint: Option<&str>,
) -> bool {
    ripdpi_runtime_services::decision_helpers::delayed_tcp_route_matches(
        &matcher.config,
        group_index,
        target,
        payload,
        host_hint,
        matcher.geo.as_deref().map(|geo| geo as &dyn GeoMatcher),
    )
}

#[cfg(test)]
mod tests {
    use std::net::SocketAddr;

    use ripdpi_config::RuntimeConfig;
    use ripdpi_runtime_decision_ports::policy_ports::TransportProtocol;

    use super::*;

    #[test]
    fn delayed_host_hint_respects_the_observed_name_and_address() {
        let mut config = RuntimeConfig { groups: vec![DesyncGroup::new(0)], ..Default::default() };
        config.groups[0].matches.filters =
            ripdpi_config::FilterSet::from_profile_entries("example.test !private.example.test !192.0.2.2/32").unwrap();
        let hint = Some("ok.example.test");
        let allowed = "192.0.2.1:443".parse().unwrap();
        assert!(delayed_route_matches_payload(&config, 0, allowed, b"opaque", hint));
        assert!(!delayed_route_matches_payload(&config, 0, "192.0.2.2:443".parse().unwrap(), b"opaque", hint));
        assert!(!delayed_route_matches_payload(
            &config,
            0,
            allowed,
            b"GET / HTTP/1.1\r\nHost: private.example.test\r\n\r\n",
            hint
        ));
    }

    #[test]
    fn route_payload_matcher_preserves_payload_matching() {
        let config = RuntimeConfig::default();
        let matcher = route_payload_matcher(&config);
        let target = SocketAddr::from(([203, 0, 113, 7], 443));

        assert_eq!(
            route_matches_transport_payload_with(
                &matcher,
                0,
                target,
                b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n",
                TransportProtocol::Tcp,
            ),
            route_matches_transport_payload(
                &config,
                0,
                target,
                b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n",
                TransportProtocol::Tcp,
            ),
        );
    }
}
