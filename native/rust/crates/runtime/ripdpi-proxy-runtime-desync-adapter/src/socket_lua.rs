//! Payload-only Lua planning for existing protected proxy sockets.

mod stream_window;

use std::io;
use std::net::SocketAddr;
use std::path::Path;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock, PoisonError};
use stream_window::StreamWindow;

use ripdpi_packets::{
    http_marker_info, parse_quic_initial, parse_quic_initial_layout, parse_tls, reassembled_tls_sni,
    second_level_domain_span, tls_marker_info,
};
use ripdpi_proxy_config::ProxyRuntimeContext;
use ripdpi_strategy_config::{LoadedStrategyConfig, ProtocolName, StepType, StrategyMatch, parse_yaml_str};
use ripdpi_strategy_registry::StrategyRegistry;
use ripdpi_strategy_trait::{
    Capabilities, ConnectionState, DesyncAction, DesyncPlan, Dissect, FlowDirection, FlowId, HttpDissect, L7Protocol,
    MarkerName, QuicDissect, StrategyContext, StrategyVerdict, TlsDissect,
};

pub use ripdpi_strategy_trait::DesyncPlan as PayloadPlan;

static NEXT_FLOW_ID: AtomicU64 = AtomicU64::new(1);

const SUPPORTS_EXTERNAL_PACKET_BACKEND: bool = cfg!(feature = "privileged-packets");

struct SocketLuaRule {
    matcher: StrategyMatch,
    tcp: StrategyRegistry,
    udp: StrategyRegistry,
}

/// Compiled Lua rules. Payloads and endpoint data remain in live calls only.
pub struct SocketLuaStrategies {
    rules: Vec<SocketLuaRule>,
}

impl SocketLuaStrategies {
    /// Loads configured scripts within the supplied app-private script jail.
    pub fn load(context: Option<&ProxyRuntimeContext>) -> io::Result<Option<Arc<Self>>> {
        let Some(context) = context else { return Ok(None) };
        let Some(yaml) = context.strategy_chain_yaml.as_deref().filter(|value| !value.trim().is_empty()) else {
            return Ok(None);
        };
        let base_dir = context
            .lua_script_base_dir
            .as_deref()
            .filter(|value| !value.trim().is_empty())
            .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "Lua script jail is required"))?;
        if !Path::new(base_dir).is_absolute() {
            return Err(io::Error::new(io::ErrorKind::InvalidInput, "Lua script jail must be absolute"));
        }
        Self::from_yaml(yaml, Path::new(base_dir))
    }

    fn from_yaml(yaml: &str, base_dir: &Path) -> io::Result<Option<Arc<Self>>> {
        let config = parse_yaml_str(yaml, base_dir).map_err(invalid_config)?;
        if SUPPORTS_EXTERNAL_PACKET_BACKEND && let Some(kind) = config.unsupported_socket_window_step() {
            return Err(io::Error::new(
                io::ErrorKind::Unsupported,
                format!("strategy step {kind} has no production socket executor"),
            ));
        }
        let mut rules = Vec::new();
        for strategy in config.strategies {
            if !strategy.steps.iter().any(|step| step.kind == StepType::Lua) {
                continue;
            }
            let skip_packet_rule = !SUPPORTS_EXTERNAL_PACKET_BACKEND && strategy.requires_external_packet_backend();
            let matcher = strategy.matcher.clone();
            let isolated = LoadedStrategyConfig {
                version: config.version,
                base_dir: config.base_dir.clone(),
                strategies: vec![strategy],
            };
            let omit_unavailable_bundled = !SUPPORTS_EXTERNAL_PACKET_BACKEND;
            let tcp = StrategyRegistry::from_loaded_socket_config(&isolated, true, omit_unavailable_bundled)
                .map_err(invalid_config)?;
            if skip_packet_rule || tcp.list().next().is_none() {
                continue;
            }
            let udp = StrategyRegistry::from_loaded_socket_config(&isolated, false, omit_unavailable_bundled)
                .map_err(invalid_config)?;
            rules.push(SocketLuaRule { matcher, tcp, udp });
        }
        Ok((!rules.is_empty()).then(|| Arc::new(Self { rules })))
    }

    /// Allocates an independent live flow whose final owner releases Lua state.
    pub fn open_flow(self: &Arc<Self>) -> SocketLuaFlow {
        SocketLuaFlow {
            strategies: Arc::clone(self),
            flow_id: FlowId(NEXT_FLOW_ID.fetch_add(1, Ordering::Relaxed)),
            packet_count: AtomicU64::new(0),
            tcp_target: OnceLock::new(),
            tcp_host: OnceLock::new(),
            tcp_payload_seen: OnceLock::new(),
            window: Mutex::new(StreamWindow::default()),
        }
    }
}

/// Per-session state. Cloning an Arc around this handle retains the same flow.
pub struct SocketLuaFlow {
    strategies: Arc<SocketLuaStrategies>,
    flow_id: FlowId,
    packet_count: AtomicU64,
    tcp_target: OnceLock<SocketAddr>,
    tcp_host: OnceLock<String>,
    tcp_payload_seen: OnceLock<()>,
    window: Mutex<StreamWindow>,
}

impl SocketLuaFlow {
    /// Returns a validated write/drop plan, or None for the ordinary built-in path.
    pub fn plan(
        &self,
        src: SocketAddr,
        dst: SocketAddr,
        proto: &str,
        payload: &[u8],
        host: Option<&str>,
        tcp_mss: Option<u16>,
    ) -> io::Result<Option<DesyncPlan>> {
        self.plan_with_hello(src, dst, proto, payload, host, tcp_mss, None)
    }

    pub fn plan_udp(
        &self,
        src: SocketAddr,
        dst: SocketAddr,
        payload: &[u8],
        host: Option<&str>,
        hello: Option<&ripdpi_packets::QuicClientHello>,
    ) -> io::Result<Option<DesyncPlan>> {
        self.plan_with_hello(src, dst, "udp", payload, host, None, hello)
    }

    fn plan_with_hello(
        &self,
        src: SocketAddr,
        dst: SocketAddr,
        proto: &str,
        payload: &[u8],
        host: Option<&str>,
        tcp_mss: Option<u16>,
        hello: Option<&ripdpi_packets::QuicClientHello>,
    ) -> io::Result<Option<DesyncPlan>> {
        let tcp = match proto {
            "tcp" => true,
            "udp" => false,
            _ => return Err(io::Error::new(io::ErrorKind::InvalidInput, "invalid Lua flow transport")),
        };
        // The stream peer can be an upstream SOCKS server after the first write.
        let dst = if tcp { *self.tcp_target.get_or_init(|| dst) } else { dst };
        let (mut dissect, protocol, detected_host) = if tcp {
            // Lock order: this is the only lock plan() takes and nothing under it calls out,
            // so it cannot nest. Writes of one flow are sequential; the lock only guards
            // the shared handle.
            let mut window = self.window.lock().unwrap_or_else(PoisonError::into_inner);
            let inspect_http = !payload.is_empty() && self.tcp_payload_seen.set(()).is_ok();
            window.dissect(src, dst, payload, inspect_http)
        } else if let Some(hello) = hello {
            let (mut dissect, _, _) = dissect_payload(src, dst, false, payload, None, false);
            dissect.proto = L7Protocol::Quic(QuicDissect { version: Some(hello.version) });
            let sni = std::str::from_utf8(hello.host()).ok().filter(|name| !name.is_empty()).map(str::to_owned);
            (dissect, Some(ProtocolName::Quic), sni)
        } else {
            dissect_payload(src, dst, false, payload, Some(payload), false)
        };
        dissect.tcp_mss = if tcp { tcp_mss } else { None };
        let host = if tcp {
            if let Some(name) = detected_host {
                let _ = self.tcp_host.set(name);
            }
            self.tcp_host.get().map(String::as_str).or(host)
        } else {
            detected_host.as_deref().or(host)
        };
        let conn =
            ConnectionState { packet_count: self.packet_count.fetch_add(1, Ordering::Relaxed).saturating_add(1) };
        let caps = Capabilities::default();
        let ctx = StrategyContext {
            dissect: &dissect,
            conn: &conn,
            caps: &caps,
            flow_id: self.flow_id,
            payload,
            direction: FlowDirection::Outbound,
        };
        for rule in &self.strategies.rules {
            if !matches_rule(&rule.matcher, src.port(), dst, protocol, host) {
                continue;
            }
            let registry = if tcp { &rule.tcp } else { &rule.udp };
            let mut plan = DesyncPlan::default();
            let Some(verdict) = registry.execute_if_handled(&ctx, &mut plan) else {
                continue;
            };
            if verdict == StrategyVerdict::FallbackPlain
                || (verdict == StrategyVerdict::Apply && plan.actions.is_empty())
            {
                plan.actions = vec![DesyncAction::Write(payload.to_vec())];
                plan.verdict = StrategyVerdict::Apply;
            }
            return Ok(Some(plan));
        }
        Ok(None)
    }
}

impl Drop for SocketLuaFlow {
    fn drop(&mut self) {
        for rule in &self.strategies.rules {
            let _ = rule.tcp.close_flow(self.flow_id);
            let _ = rule.udp.close_flow(self.flow_id);
        }
    }
}

fn invalid_config(error: impl std::fmt::Display) -> io::Error {
    // Do not include script error text: Lua can place payload bytes in an error.
    let _ = error;
    io::Error::new(io::ErrorKind::InvalidInput, "invalid Lua socket strategy configuration")
}

fn matches_rule(
    matcher: &StrategyMatch,
    src: u16,
    dst: SocketAddr,
    protocol: Option<ProtocolName>,
    host: Option<&str>,
) -> bool {
    (matcher.port.is_empty() || matcher.port.contains(&src) || matcher.port.contains(&dst.port()))
        && (matcher.proto.is_empty()
            || matcher.proto.contains(&ProtocolName::Any)
            || protocol.is_some_and(|proto| matcher.proto.contains(&proto)))
        && matcher.matches_destination(host, Some(dst.ip()))
}

fn dissect_payload(
    src: SocketAddr,
    dst: SocketAddr,
    tcp: bool,
    payload: &[u8],
    head: Option<&[u8]>,
    inspect_http: bool,
) -> (Dissect, Option<ProtocolName>, Option<String>) {
    let mut dissect =
        Dissect { src_port: src.port(), dst_port: dst.port(), is_ipv6: dst.is_ipv6(), ..Dissect::default() };
    dissect.markers.insert(MarkerName::Data, 0);
    dissect.markers.insert(MarkerName::End, payload.len());
    let Some(head) = head else {
        return (dissect, None, None);
    };
    // Protocol comes from the stream head; markers and host come from this payload only.
    dissect.proto = ripdpi_protocol_detect::classify_l7(head, src.port(), dst.port(), !tcp);
    let mut protocol = protocol_name(&dissect.proto);
    let mut hostname = None;
    if tcp {
        if let Some(hello) = reassembled_tls_sni(payload) {
            hostname = Some(String::from_utf8_lossy(&hello.host).into_owned());
            protocol = Some(ProtocolName::Tls);
            dissect.proto = L7Protocol::Tls(TlsDissect { sni: hostname.clone(), is_client_hello: true });
            dissect.markers.insert(MarkerName::ExtLen, hello.ext_len_start);
            dissect.markers.insert(MarkerName::SniExt, hello.sni_ext_start);
            if let Some(markers) = hello.contiguous_markers {
                insert_host_markers(&mut dissect, payload, markers.host_start, markers.host_end);
            }
        } else if let Some(host) = parse_tls(payload) {
            hostname = Some(String::from_utf8_lossy(host).into_owned());
            protocol = Some(ProtocolName::Tls);
            dissect.proto = L7Protocol::Tls(TlsDissect { sni: hostname.clone(), is_client_hello: true });
            if let Some(info) = tls_marker_info(payload) {
                insert_host_markers(&mut dissect, payload, info.host_start, info.host_end);
                dissect.markers.insert(MarkerName::ExtLen, info.ext_len_start);
                dissect.markers.insert(MarkerName::SniExt, info.sni_ext_start);
            }
        } else if inspect_http
            && ripdpi_packets::http_request_head_end(payload).is_some()
            && let Some(info) = http_marker_info(payload)
        {
            hostname = ripdpi_packets::http_request_authority(payload)
                .map(|authority| String::from_utf8_lossy(authority.host).into_owned());
            protocol = Some(ProtocolName::Http);
            dissect.proto = L7Protocol::Http(HttpDissect { host: hostname.clone(), is_request: true });
            insert_host_markers(&mut dissect, payload, info.host_start, info.host_end);
            dissect.markers.insert(MarkerName::HttpMethod, info.method_start);
        }
    } else if let Some(quic) = parse_quic_initial(payload) {
        protocol = Some(ProtocolName::Quic);
        dissect.proto = L7Protocol::Quic(QuicDissect { version: Some(quic.version) });
        if let Some(layout) = parse_quic_initial_layout(payload) {
            hostname = layout
                .info
                .client_hello
                .get(layout.info.tls_info.host_start..layout.info.tls_info.host_end)
                .map(|host| String::from_utf8_lossy(host).into_owned());
        }
    }
    (dissect, protocol, hostname)
}

fn protocol_name(proto: &L7Protocol) -> Option<ProtocolName> {
    match proto {
        L7Protocol::Tls(_) => Some(ProtocolName::Tls),
        L7Protocol::Http(_) => Some(ProtocolName::Http),
        L7Protocol::Quic(_) => Some(ProtocolName::Quic),
        L7Protocol::WireGuard(_) => Some(ProtocolName::Wireguard),
        L7Protocol::Dtls(_) => Some(ProtocolName::Dtls),
        L7Protocol::Dht(_) => Some(ProtocolName::Dht),
        L7Protocol::Mtproto(_) => Some(ProtocolName::Mtproto),
        L7Protocol::Stun(_) => Some(ProtocolName::Stun),
        L7Protocol::Dns(_) => Some(ProtocolName::Dns),
        _ => None,
    }
}

fn insert_host_markers(dissect: &mut Dissect, payload: &[u8], start: usize, end: usize) {
    dissect.markers.insert(MarkerName::Host, start);
    dissect.markers.insert(MarkerName::HostEnd, end);
    if let Some((left, right)) = payload.get(start..end).and_then(second_level_domain_span) {
        dissect.markers.insert(MarkerName::HostSld, start + left);
        dissect.markers.insert(MarkerName::HostMidSld, start + left + (right - left) / 2);
        dissect.markers.insert(MarkerName::HostEndSld, start + right);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    struct Scripts(std::path::PathBuf);
    impl Scripts {
        fn new(script: &str) -> Self {
            let dir = std::env::temp_dir().join(format!(
                "ripdpi-socket-lua-{}-{}",
                std::process::id(),
                NEXT_FLOW_ID.fetch_add(1, Ordering::Relaxed)
            ));
            std::fs::create_dir_all(&dir).unwrap();
            std::fs::write(dir.join("candidate.lua"), script).unwrap();
            Self(dir)
        }
        fn load(&self, rules: &str) -> Arc<SocketLuaStrategies> {
            SocketLuaStrategies::from_yaml(&format!("version: 1\nstrategies:\n{rules}"), &self.0).unwrap().unwrap()
        }
    }
    impl Drop for Scripts {
        fn drop(&mut self) {
            let _ = std::fs::remove_dir_all(&self.0);
        }
    }
    fn endpoints() -> (SocketAddr, SocketAddr) {
        ("127.0.0.1:1234".parse().unwrap(), "127.0.0.1:443".parse().unwrap())
    }
    fn rule(id: &str, function: &str, policy: &str, matcher: &str) -> String {
        format!(
            "  - id: {id}\n    on_fail: {policy}\n{matcher}    steps:\n      - type: lua\n        function: {function}\n        script_paths: [candidate.lua]\n"
        )
    }

    #[test]
    fn fragmented_tls_host_markers_reference_original_stream() {
        let original = include_bytes!(
            "../../../../network/crates/foundation/ripdpi-packets/tests/fixtures/curl_tls13_example_com.bin"
        );
        let host_start = original.windows(b"example.com".len()).position(|part| part == b"example.com").unwrap();
        let split = host_start - 5 + 3;
        let body = &original[5..];
        let mut bytes = vec![0x16, 0x03, 0x03];
        bytes.extend_from_slice(&(split as u16).to_be_bytes());
        bytes.extend_from_slice(&body[..split]);
        bytes.extend_from_slice(&[0x16, 0x03, 0x03]);
        bytes.extend_from_slice(&((body.len() - split) as u16).to_be_bytes());
        bytes.extend_from_slice(&body[split..]);
        let (src, dst) = endpoints();
        let (dissect, protocol, host) = dissect_payload(src, dst, true, &bytes, Some(&bytes), true);
        assert_eq!(protocol, Some(ProtocolName::Tls));
        assert_eq!(host.as_deref(), Some("example.com"));
        for marker in
            [MarkerName::Host, MarkerName::HostEnd, MarkerName::HostSld, MarkerName::HostMidSld, MarkerName::HostEndSld]
        {
            assert!(!dissect.markers.contains_key(&marker));
        }
        assert!(dissect.markers.contains_key(&MarkerName::ExtLen));
        assert!(dissect.markers.contains_key(&MarkerName::SniExt));

        let scripts = Scripts::new(
            "function range(d) return tostring(resolve_range(d.dis.payload,d.l7payload,'host,endhost-1',true)) end",
        );
        let strategies = scripts.load(&rule("range", "range", "drop", ""));
        let plan = strategies.open_flow().plan(src, dst, "tcp", &bytes, None, None).unwrap().unwrap();
        assert_eq!(plan.actions, vec![DesyncAction::Write(b"nil".to_vec())]);

        let split = 40;
        let mut contiguous = vec![0x16, 0x03, 0x03];
        contiguous.extend_from_slice(&(split as u16).to_be_bytes());
        contiguous.extend_from_slice(&body[..split]);
        contiguous.extend_from_slice(&[0x16, 0x03, 0x03]);
        contiguous.extend_from_slice(&((body.len() - split) as u16).to_be_bytes());
        contiguous.extend_from_slice(&body[split..]);
        let (dissect, _, host) = dissect_payload(src, dst, true, &contiguous, Some(&contiguous), true);
        assert_eq!(host.as_deref(), Some("example.com"));
        assert_eq!(dissect.markers.get(&MarkerName::Host), Some(&(host_start + 5)));
        assert_eq!(dissect.markers.get(&MarkerName::HostEnd), Some(&(host_start + 5 + 11)));
    }

    #[test]
    fn http_authority_metadata_preserves_raw_host_markers() {
        let scripts = Scripts::new(
            "function host(d) return (d.dis.hostname or 'unknown') .. '|' .. string.sub(d.payload, d.pos('host')+1, d.pos('endhost')) end",
        );
        let strategies = scripts.load(&rule("host", "host", "drop", ""));
        let (src, dst) = endpoints();
        for payload in [
            &b"GET http://real.example/path HTTP/1.1\r\nHost: decoy.example\r\n\r\n"[..],
            &b"CONNECT real.example:443 HTTP/1.1\r\nHost: decoy.example\r\n\r\n"[..],
        ] {
            let plan = strategies.open_flow().plan(src, dst, "tcp", payload, None, None).unwrap().unwrap();
            assert_eq!(plan.actions, vec![DesyncAction::Write(b"real.example|decoy.example".to_vec())]);
        }
        let ambiguous = b"GET / HTTP/1.1\r\nHost: first.example\r\nHost: second.example\r\n\r\n";
        let plan = strategies.open_flow().plan(src, dst, "tcp", ambiguous, None, None).unwrap().unwrap();
        assert_eq!(plan.actions, vec![DesyncAction::Write(b"unknown|first.example".to_vec())]);
    }

    #[test]
    fn protocol_detection_reaches_lua_with_wireguard_and_dtls_subtypes() {
        let scripts = Scripts::new("function kind(d) return d.l7payload end");
        let strategies = scripts.load(&rule("kind", "kind", "drop", ""));
        let (src, dst) = endpoints();
        for (kind, length, expected) in [
            (1, 148, "wireguard_initiation"),
            (2, 92, "wireguard_response"),
            (3, 64, "wireguard_cookie"),
            (4, 32, "wireguard_keepalive"),
            (4, 64, "wireguard_data"),
        ] {
            let mut payload = vec![0; length];
            payload[0] = kind;
            let result = strategies.open_flow().plan(src, dst, "udp", &payload, None, None).unwrap().unwrap();
            assert_eq!(result.actions, vec![DesyncAction::Write(expected.as_bytes().to_vec())]);
        }
        for (epoch, kind, expected) in
            [(0, 1, "dtls_client_hello"), (0, 2, "dtls_server_hello"), (0, 11, "unknown"), (1, 2, "unknown")]
        {
            let mut payload = [0; 26];
            payload[..3].copy_from_slice(&[22, 0xfe, 0xfd]);
            payload[4] = epoch;
            payload[12] = 13;
            payload[13] = kind;
            payload[16] = 42;
            payload[24] = 1;
            let result = strategies.open_flow().plan(src, dst, "udp", &payload, None, None).unwrap().unwrap();
            assert_eq!(result.actions, vec![DesyncAction::Write(expected.as_bytes().to_vec())]);
        }
    }

    #[test]
    fn socket_load_requires_absolute_jail_and_ignores_builtin_only_yaml() {
        assert!(SocketLuaStrategies::load(None).unwrap().is_none());
        let yaml = format!("version: 1\nstrategies:\n{}", rule("lua", "write", "drop", ""));
        let mut context = ProxyRuntimeContext { strategy_chain_yaml: Some(yaml), ..ProxyRuntimeContext::default() };
        assert!(SocketLuaStrategies::load(Some(&context)).is_err());
        context.lua_script_base_dir = Some("relative".to_owned());
        assert!(SocketLuaStrategies::load(Some(&context)).is_err());
        context.lua_script_base_dir = Some("/missing-ripdpi-script-directory".to_owned());
        context.strategy_chain_yaml =
            Some("version: 1\nstrategies:\n  - id: split\n    steps:\n      - type: split\n".to_owned());
        assert!(SocketLuaStrategies::load(Some(&context)).unwrap().is_none());
    }

    #[test]
    fn socket_admission_handles_window_steps_by_edition() {
        for kind in ["wsize", "wssize"] {
            for prefix in ["", "      - type: split\n"] {
                let context = ProxyRuntimeContext {
                    strategy_chain_yaml: Some(format!(
                        "version: 1\nstrategies:\n  - id: window\n    steps:\n{prefix}      - type: {kind}\n"
                    )),
                    lua_script_base_dir: Some("/missing-ripdpi-script-directory".to_owned()),
                    ..ProxyRuntimeContext::default()
                };
                let result = SocketLuaStrategies::load(Some(&context));
                if SUPPORTS_EXTERNAL_PACKET_BACKEND {
                    let Err(error) = result else { panic!("{kind} must fail production admission") };
                    assert_eq!(error.kind(), io::ErrorKind::Unsupported);
                    assert!(error.to_string().contains(kind));
                } else {
                    assert!(result.unwrap().is_none());
                }
            }
        }
    }

    #[test]
    fn lua_rule_checks_the_target_host_and_destination_subnet() {
        let scripts = Scripts::new("function write(d) return 'matched' end");
        let matcher = "    match:\n      hosts: ['example.test', '!private.example.test', '^ok.private.example.test', '192.0.2.0/24', '!192.0.2.8/32']\n";
        let strategies = scripts.load(&rule("scoped", "write", "drop", matcher));
        let src = "192.0.2.2:1234".parse().unwrap();
        let flow = strategies.open_flow();
        let dst = "192.0.2.2:443".parse().unwrap();
        let request = b"GET / HTTP/1.1\r\nHost: private.example.test\r\n\r\n";
        for payload in [request.as_slice(), b"later"] {
            assert!(flow.plan(src, dst, "tcp", payload, Some("example.test"), None).unwrap().is_none());
        }
        for (host, dst, matched) in [
            (Some("ok.private.example.test"), "192.0.2.2:443", true),
            (Some("sub.ok.private.example.test"), "192.0.2.2:443", false),
            (Some("Example.Test."), "192.0.2.8:443", false),
            (Some("Example.Test."), "198.51.100.2:443", false),
            (None, "192.0.2.2:443", false),
        ] {
            let plan = strategies.open_flow().plan(src, dst.parse().unwrap(), "tcp", b"data", host, None).unwrap();
            assert_eq!(plan.is_some(), matched, "{host:?} {dst}");
            if let Some(plan) = plan {
                assert_eq!(plan.actions, vec![DesyncAction::Write(b"matched".to_vec())]);
            }
        }
    }

    #[test]
    fn socket_rules_keep_matchers_and_failure_policies() {
        let scripts = Scripts::new(
            "function unsupported(d) d.rawsend('bad'); return 'early' end\nfunction write(d) return 'good' end",
        );
        let rules = rule("first", "unsupported", "next_strategy", "")
            + &rule(
                "second",
                "write",
                "drop",
                "    match:\n      proto: [http]\n      port: [443]\n      hosts: [example.org]\n",
            );
        let strategies = scripts.load(&rules);
        let flow = strategies.open_flow();
        let (src, dst) = endpoints();
        let payload = b"GET / HTTP/1.1\r\nHost: sub.example.org\r\n\r\n";
        let plan = flow.plan(src, dst, "tcp", payload, None, None).unwrap().unwrap();
        assert_eq!(plan.actions, vec![DesyncAction::Write(b"good".to_vec())]);
        assert!(flow.plan(src, dst, "tcp", b"unknown", Some("example.org"), None).unwrap().is_none());
        assert!(flow.plan(src, dst, "tcp", payload, Some("notexample.org"), None).unwrap().is_none());
        assert!(
            strategies
                .open_flow()
                .plan(src, "127.0.0.1:80".parse().unwrap(), "tcp", payload, None, None)
                .unwrap()
                .is_none()
        );
        assert!(flow.plan(src, dst, "udp", payload, None, None).unwrap().is_none());
        for policy in ["fallback_plain", "drop"] {
            let strategies =
                scripts.load(&(rule("first", "unsupported", policy, "") + &rule("second", "write", "drop", "")));
            let plan = strategies.open_flow().plan(src, dst, "tcp", payload, None, None).unwrap().unwrap();
            if policy == "drop" {
                assert_eq!(plan.verdict, StrategyVerdict::Drop);
                assert!(plan.actions.is_empty());
            } else {
                assert_eq!(plan.actions, vec![DesyncAction::Write(payload.to_vec())]);
            }
        }
    }

    #[test]
    fn legacy_bundled_rules_follow_edition_policy_without_hiding_custom_errors() {
        let scripts = Scripts::new("function write(d) return 'custom' end");
        let lib = scripts.0.join("zapret-lib.lua");
        let strategy = scripts.0.join("zapret-antidpi.lua");
        std::fs::write(&lib, include_bytes!("../../../../../../app/src/play/assets/lua/zapret-lib.lua")).unwrap();
        std::fs::write(&strategy, include_bytes!("../../../../../../app/src/play/assets/lua/zapret-antidpi.lua"))
            .unwrap();
        let stock_rule = |id, function| {
            rule(id, function, "drop", "").replace("candidate.lua", "zapret-lib.lua, zapret-antidpi.lua")
        };
        let load = |rules| SocketLuaStrategies::from_yaml(&format!("version: 1\nstrategies:\n{rules}"), &scripts.0);
        let payload = b"GET / HTTP/1.1\r\nHost: example.org\r\n\r\n";
        let (src, dst) = endpoints();
        let legacy = stock_rule("legacy", "rst");
        let current = stock_rule("current", "http_hostcase");
        let result = load(legacy.clone() + &current);
        if SUPPORTS_EXTERNAL_PACKET_BACKEND {
            assert!(matches!(result, Err(error) if error.kind() == io::ErrorKind::InvalidInput));
            return;
        }

        let plan = result.unwrap().unwrap().open_flow().plan(src, dst, "tcp", payload, None, None).unwrap().unwrap();
        assert_eq!(plan.actions, vec![DesyncAction::Write(b"GET / HTTP/1.1\r\nhost: example.org\r\n\r\n".to_vec())]);
        assert!(load(legacy.clone()).unwrap().is_none());

        let typed_legacy =
            rule("typed", "write", "drop", "").replace("    steps:\n", "    steps:\n      - type: fake_rst\n");
        let plan = load(typed_legacy.clone() + &current)
            .unwrap()
            .unwrap()
            .open_flow()
            .plan(src, dst, "tcp", payload, None, None)
            .unwrap()
            .unwrap();
        assert_eq!(plan.actions, vec![DesyncAction::Write(b"GET / HTTP/1.1\r\nhost: example.org\r\n\r\n".to_vec())]);

        let missing_custom_steps =
            "      - type: lua\n        function: not_found\n        script_paths: [candidate.lua]\n";
        assert!(
            matches!(load(legacy.clone() + missing_custom_steps), Err(error) if error.kind() == io::ErrorKind::InvalidInput)
        );
        let escaped = rule("escape", "write", "drop", "").replace("candidate.lua", "../zapret-antidpi.lua");
        assert!(matches!(load(legacy.clone() + &escaped), Err(error) if error.kind() == io::ErrorKind::InvalidInput));
        std::fs::remove_file(strategy).unwrap();
        let plan = load(legacy + &rule("custom", "write", "drop", ""))
            .unwrap()
            .unwrap()
            .open_flow()
            .plan(src, dst, "tcp", payload, None, None)
            .unwrap()
            .unwrap();
        assert_eq!(plan.actions, vec![DesyncAction::Write(b"custom".to_vec())]);
        std::fs::write(scripts.0.join("candidate.lua"), "function malformed(").unwrap();
        assert!(matches!(load(typed_legacy), Err(error) if error.kind() == io::ErrorKind::InvalidInput));
    }

    #[test]
    fn socket_flow_state_is_owned_and_released() {
        let scripts =
            Scripts::new("function counter(d) d.conn.count=(d.conn.count or 0)+1; return tostring(d.conn.count) end");
        let strategies = scripts.load(&rule("state", "counter", "drop", ""));
        let first = strategies.open_flow();
        let second = strategies.open_flow();
        let (src, dst) = endpoints();
        for expected in [b"1", b"2"] {
            let plan = first.plan(src, dst, "tcp", b"original", None, None).unwrap().unwrap();
            assert_eq!(plan.actions, vec![DesyncAction::Write(expected.to_vec())]);
        }
        let plan = second.plan(src, dst, "tcp", b"original", None, None).unwrap().unwrap();
        assert_eq!(plan.actions, vec![DesyncAction::Write(b"1".to_vec())]);
        let id = first.flow_id;
        assert!(strategies.rules[0].tcp.has_flow(id));
        drop(first);
        assert!(!strategies.rules[0].tcp.has_flow(id));
        assert!(strategies.rules[0].tcp.has_flow(second.flow_id));
    }

    #[test]
    fn socket_udp_rewrite_has_one_real_write_and_jail_rejects_escape() {
        let scripts = Scripts::new("function write(d) assert(d.dis.tcp==nil); return 'new datagram' end");
        let strategies = scripts.load(&rule("udp", "write", "drop", ""));
        let (src, dst) = endpoints();
        let plan = strategies.open_flow().plan(src, dst, "udp", b"original", None, None).unwrap().unwrap();
        assert_eq!(plan.actions, vec![DesyncAction::Write(b"new datagram".to_vec())]);
        let yaml = format!(
            "version: 1\nstrategies:\n{}",
            rule("escape", "write", "drop", "").replace("candidate.lua", "../candidate.lua")
        );
        assert!(SocketLuaStrategies::from_yaml(&yaml, &scripts.0).is_err());
    }
    #[test]
    fn socket_mss_is_current_and_udp_has_no_measurement() {
        let scripts = Scripts::new("function report(d) return tostring(d.tcp_mss) end");
        let strategies = scripts.load(&rule("mss", "report", "drop", ""));
        let flow = strategies.open_flow();
        let (src, dst) = endpoints();
        for (proto, supplied, expected) in [
            ("tcp", Some(536), "536"),
            ("tcp", Some(1200), "1200"),
            ("tcp", None, "1460"),
            ("tcp", Some(0), "1460"),
            ("udp", Some(536), "1460"),
        ] {
            let plan = flow.plan(src, dst, proto, b"x", None, supplied).unwrap().unwrap();
            assert_eq!(plan.actions, vec![DesyncAction::Write(expected.as_bytes().to_vec())]);
        }
    }
}

#[cfg(test)]
mod stream_window_regressions {
    use super::*;

    const HELLO: &[u8] = include_bytes!(
        "../../../../network/crates/foundation/ripdpi-packets/tests/fixtures/curl_tls13_example_com.bin"
    );

    fn pseudo_random(len: usize) -> Vec<u8> {
        let mut state: u32 = 0x9E37_79B9;
        (0..len)
            .map(|_| {
                state = state.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
                (state >> 24) as u8
            })
            .collect()
    }

    fn load(tag: &str, matcher: &str) -> (Arc<SocketLuaStrategies>, std::path::PathBuf) {
        let dir = std::env::temp_dir().join(format!(
            "ripdpi-window-{tag}-{}-{}",
            std::process::id(),
            NEXT_FLOW_ID.fetch_add(1, Ordering::Relaxed)
        ));
        std::fs::create_dir_all(&dir).unwrap();
        std::fs::write(dir.join("candidate.lua"), "function report(d) return d.l7payload end").unwrap();
        let yaml = format!(
            "version: 1\nstrategies:\n  - id: report\n    on_fail: drop\n{matcher}    steps:\n      - type: lua\n        function: report\n        script_paths: [candidate.lua]\n"
        );
        (SocketLuaStrategies::from_yaml(&yaml, &dir).unwrap().unwrap(), dir)
    }

    fn write(flow: &SocketLuaFlow, payload: &[u8]) -> Option<Vec<u8>> {
        write_to(flow, 443, payload)
    }

    fn write_to(flow: &SocketLuaFlow, port: u16, payload: &[u8]) -> Option<Vec<u8>> {
        let src = "127.0.0.1:1234".parse().unwrap();
        let dst = format!("127.0.0.1:{port}").parse().unwrap();
        flow.plan(src, dst, "tcp", payload, None, None).unwrap().map(|plan| match plan.actions.as_slice() {
            [DesyncAction::Write(bytes)] => bytes.clone(),
            other => panic!("unexpected actions {other:?}"),
        })
    }

    #[test]
    fn dns_profile_uses_the_tcp_prefix_and_each_udp_datagram() {
        let (strategies, dir) = load("dns", "    match:\n      proto: [dns]\n");
        let query = b"\x12\x34\x01\x00\x00\x01\x00\x00\x00\x00\x00\x00\x01a\x00\x00\x01\x00\x01";
        let mut response = *query;
        response[2] = 0x81;
        let src = "127.0.0.1:53000".parse().unwrap();
        let dst = "127.0.0.1:53".parse().unwrap();
        let udp = strategies.open_flow();
        for (body, subtype) in [(query.as_slice(), b"dns_query".as_slice()), (&response, b"dns_response")] {
            let tcp = strategies.open_flow();
            let framed = [&[0, 19][..], body].concat();
            assert_eq!(write_to(&tcp, 53, &[]), None);
            assert_eq!(write_to(&tcp, 53, &framed[..5]), None);
            assert_eq!(write_to(&tcp, 53, &framed[5..]), Some(subtype.to_vec()));
            let plan = udp.plan_udp(src, dst, body, None, None).unwrap().unwrap();
            assert_eq!(plan.actions, vec![DesyncAction::Write(subtype.to_vec())]);
        }
        assert!(udp.plan_udp(src, dst, &[0; 12], None, None).unwrap().is_none());
        assert!(udp.plan_udp(src, "127.0.0.1:443".parse().unwrap(), query, None, None).unwrap().is_none());
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn socket_reports_split_peer_handshake_and_individual_xmpp_stages() {
        let (strategies, dir) = load("negotiation", "");
        let flow = strategies.open_flow();
        let mut peer = b"\x13BitTorrent protocol".to_vec();
        peer.extend_from_slice(&[0; 48]);
        assert_eq!(write(&flow, &peer[..64]).as_deref(), Some(b"unknown".as_slice()));
        assert_eq!(write(&flow, &peer[64..]).as_deref(), Some(b"bt_handshake".as_slice()));
        assert_eq!(write(&flow, &peer).as_deref(), Some(b"unknown".as_slice()));

        let flow = strategies.open_flow();
        let opening = b"<?xml version='1.0'?><stream:stream xmlns='jabber:client' xmlns:stream='http://etherx.jabber.org/streams'>";
        assert_eq!(write(&flow, &opening[..70]).as_deref(), Some(b"unknown".as_slice()));
        assert_eq!(write(&flow, &opening[70..]).as_deref(), Some(b"xmpp_stream".as_slice()));
        assert_eq!(write(&flow, b"<message/>").as_deref(), Some(b"unknown".as_slice()));
        assert_eq!(write(&flow, b"<start").as_deref(), Some(b"unknown".as_slice()));
        assert_eq!(
            write(&flow, b"tls xmlns='urn:ietf:params:xml:ns:xmpp-tls'/>").as_deref(),
            Some(b"xmpp_starttls".as_slice())
        );
        assert_eq!(write(&flow, b"opaque").as_deref(), Some(b"unknown".as_slice()));
        let features = b"<stream:features>";
        let offer = b"<starttls xmlns='urn:ietf:params:xml:ns:xmpp-tls'/>";
        for split in [0, 7, features.len()] {
            let receiver = strategies.open_flow();
            let first = [opening.as_slice(), &features[..split]].concat();
            assert_eq!(write(&receiver, &first).as_deref(), Some(b"xmpp_stream".as_slice()));
            if split < features.len() {
                assert_eq!(write(&receiver, &features[split..]).as_deref(), Some(b"xmpp_features".as_slice()));
            }
            assert_eq!(write(&receiver, offer).as_deref(), Some(b"unknown".as_slice()));
            assert_eq!(write(&receiver, b"</stream:fea").as_deref(), Some(b"unknown".as_slice()));
            let end = b"tures><proceed xmlns='urn:ietf:params:xml:ns:xmpp-tls'/>";
            assert_eq!(write(&receiver, end).as_deref(), Some(b"xmpp_proceed".as_slice()));
            assert_eq!(write(&receiver, opening).as_deref(), Some(b"unknown".as_slice()));
        }
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn later_ciphertext_writes_are_not_classified() {
        let noise = pseudo_random(1400);
        let (mtproto, dir) = load("mtproto", "    match:\n      proto: [mtproto]\n");
        let flow = mtproto.open_flow();
        assert_eq!(write(&flow, HELLO), None);
        assert_eq!(write(&flow, &noise), None);
        std::fs::remove_dir_all(dir).unwrap();

        let (report, dir) = load("report", "");
        let flow = report.open_flow();
        assert_eq!(write(&flow, HELLO).as_deref(), Some(b"tls_client_hello".as_slice()));
        assert_eq!(write(&flow, &noise).as_deref(), Some(b"unknown".as_slice()));
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn short_first_writes_keep_the_window_open() {
        let rest = &HELLO[5..];
        let (tls, dir) = load("tls", "    match:\n      proto: [tls]\n");
        let flow = tls.open_flow();
        assert_eq!(write(&flow, &HELLO[..5]), None);
        assert!(write(&flow, rest).is_some());
        assert_eq!(write(&flow, &pseudo_random(1400)), None);
        std::fs::remove_dir_all(dir).unwrap();

        let (any, dir) = load("short", "    match:\n      proto: [mtproto, tls]\n");
        let flow = any.open_flow();
        // Port 5222 keeps the result independent of the port-gated MTProto heuristic.
        assert_eq!(write_to(&flow, 5222, &[0x12, 0x34, 0x56]), None);
        assert_eq!(write_to(&flow, 5222, &pseudo_random(1400)), None);
        assert_eq!(write_to(&flow, 5222, HELLO), None);
        std::fs::remove_dir_all(dir).unwrap();
    }
}

#[cfg(test)]
mod http_stream_regressions {
    use super::*;

    #[test]
    fn lua_http_classification_stops_after_first_tcp_payload() {
        let dir =
            std::env::temp_dir().join(format!("ripdpi-http-flow-{}", NEXT_FLOW_ID.fetch_add(1, Ordering::Relaxed)));
        std::fs::create_dir_all(&dir).unwrap();
        std::fs::write(dir.join("candidate.lua"), "function report(d) return d.l7payload end").unwrap();
        let strategies = SocketLuaStrategies::from_yaml("version: 1\nstrategies:\n  - id: report\n    steps:\n      - type: lua\n        function: report\n        script_paths: [candidate.lua]\n", &dir).unwrap().unwrap();
        let http = b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n";
        let src = "127.0.0.1:1234".parse().unwrap();
        let dst = "127.0.0.1:80".parse().unwrap();
        for first in [http.as_slice(), b"PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n".as_slice()] {
            let flow = strategies.open_flow();
            let initial = flow.plan(src, dst, "tcp", first, None, None).unwrap().unwrap();
            if first == http {
                assert_eq!(initial.actions, vec![DesyncAction::Write(b"http_req".to_vec())]);
            }
            let body = flow.plan(src, dst, "tcp", http, None, None).unwrap().unwrap();
            assert_eq!(body.actions, vec![DesyncAction::Write(b"unknown".to_vec())]);
        }
        std::fs::remove_dir_all(dir).unwrap();
    }
}
