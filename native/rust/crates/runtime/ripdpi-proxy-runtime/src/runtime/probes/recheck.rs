use std::io::{self, Read};
use std::net::{SocketAddr, TcpStream};
use std::sync::Arc;
use std::time::Instant;

use crate::runtime::routing::connect_target_candidates_with_policy;
use crate::runtime::state::RuntimeState;
use crate::runtime::state::learning::direct_path::now_millis;
use crate::runtime::state::model::desync::{DesyncSendRequest, OutboundSendError, TcpExecutionDisposition};
use crate::runtime::state::model::payload::tls_server_hello_version;
use crate::runtime::state::model::types::{RuntimeOutboundProgress, RuntimeTransportProtocol};
use ripdpi_proxy_runtime_adapter::model::{proxy_config::network_snapshot_identity, services::LearnedHostProbe};

pub(in crate::runtime) struct HostRecheck(RuntimeState);

impl HostRecheck {
    pub(in crate::runtime) fn install(state: &RuntimeState) -> Arc<dyn LearnedHostProbe> {
        let probe: Arc<dyn LearnedHostProbe> = Arc::new(Self(state.clone()));
        state.set_learned_host_probe(Some(&probe));
        probe
    }
}

impl LearnedHostProbe for HostRecheck {
    fn network_identity(&self) -> Option<String> {
        let network = self.0.current_network_snapshot()?;
        (!self.0.shutdown_requested()
            && !matches!(network.transport.as_str(), "" | "none" | "unknown")
            && !network.captive_portal)
            .then(|| format!("{}:{}", network_snapshot_identity(&network), network.captured_at_ms))
    }

    fn check(&self, host: &str, deadline: Instant) -> io::Result<usize> {
        if self.0.remote_dns_upstream().is_some() || self.0.shutdown_requested() {
            return Err(io::ErrorKind::Unsupported.into());
        }
        let targets: Vec<_> =
            self.0.resolve_tcp_addresses(host, deadline).into_iter().map(|ip| SocketAddr::new(ip, 443)).collect();
        self.check_learned_targets(host, &targets, deadline)
    }
}

impl HostRecheck {
    fn check_learned_targets(&self, host: &str, targets: &[SocketAddr], deadline: Instant) -> io::Result<usize> {
        let payload = ripdpi_proxy_runtime_adapter::protocol_payload::build_probe_client_hello(host);
        let mut last_error = io::ErrorKind::NotFound.into();
        for (index, &target) in targets.iter().enumerate() {
            let remaining = deadline.checked_duration_since(Instant::now()).ok_or(io::ErrorKind::TimedOut)?;
            if self.0.shutdown_requested() {
                return Err(io::ErrorKind::Interrupted.into());
            }
            let budget = remaining / u32::try_from(targets.len() - index).unwrap_or(u32::MAX);
            match self.connect_recheck_target(host, target, &payload, budget) {
                Ok((stream, group, _slot)) => {
                    return self.exchange_recheck(host, target, &payload, stream, group, deadline);
                }
                Err(error) => last_error = error,
            }
        }
        Err(last_error)
    }

    fn connect_recheck_target(
        &self,
        host: &str,
        target: SocketAddr,
        payload: &[u8],
        timeout: std::time::Duration,
    ) -> io::Result<(TcpStream, usize, Option<ripdpi_session_limit::ExitIpSessionGuard>)> {
        if self.0.owned_stack_required_for_transparent_target(target, Some(host), now_millis()) {
            return Err(io::ErrorKind::Unsupported.into());
        }
        let group = self.0.select_recheck_group(target, payload).ok_or(io::ErrorKind::Unsupported)?;
        let egress = self.0.destination_egress(target, Some(host), RuntimeTransportProtocol::Tcp);
        let mut policy =
            self.0.route_connect_policy(group, Some(payload), false, egress).ok_or(io::ErrorKind::PermissionDenied)?;
        policy.connect_timeout = Some(policy.connect_timeout.unwrap_or(timeout).min(timeout));
        let (stream, guard) =
            connect_target_candidates_with_policy(&[target], Some(host), &self.0, group, &policy, true)?;
        Ok((stream, group, guard))
    }

    fn exchange_recheck(
        &self,
        host: &str,
        target: SocketAddr,
        payload: &[u8],
        mut stream: TcpStream,
        group: usize,
        deadline: Instant,
    ) -> io::Result<usize> {
        stream
            .set_write_timeout(Some(deadline.checked_duration_since(Instant::now()).ok_or(io::ErrorKind::TimedOut)?))?;
        let progress = RuntimeOutboundProgress::single_payload(payload.len());
        let lua = self.0.new_lua_flow();
        let sent = self
            .0
            .send_tcp_desync_payload(
                &mut stream,
                DesyncSendRequest {
                    fake_ttl_attempt: None,
                    evolution_attempt: None,
                    lua_flow: lua.as_deref(),
                    group_index: group,
                    group_override: None,
                    payload,
                    progress: progress.into_adapter(),
                    host: Some(host),
                    target,
                },
            )
            .map_err(OutboundSendError::into_io_error)?;
        if sent.bytes_committed != payload.len()
            || matches!(
                sent.execution_receipt.disposition,
                TcpExecutionDisposition::PlanFailedPlainFallback | TcpExecutionDisposition::ExecutionFailed
            )
        {
            return Err(io::ErrorKind::InvalidData.into());
        }
        read_server_hello(&mut stream, deadline).then_some(group).ok_or(io::ErrorKind::InvalidData.into())
    }
}

fn read_server_hello(stream: &mut TcpStream, deadline: Instant) -> bool {
    let mut data = Vec::new();
    let mut chunk = [0; 2048];
    while data.len() < 65_536 {
        let Some(remaining) = deadline.checked_duration_since(Instant::now()) else {
            break;
        };
        if stream.set_read_timeout(Some(remaining)).is_err() {
            break;
        }
        let Ok(count) = stream.read(&mut chunk) else {
            break;
        };
        if count == 0 {
            break;
        }
        data.extend_from_slice(&chunk[..count]);
        if data[0] != 0x16 || data.get(5).is_some_and(|&kind| kind != 2) {
            break;
        }
        if tls_server_hello_version(&data).is_some() {
            return true;
        }
    }
    false
}

#[cfg(all(test, not(feature = "loom")))]
mod tests {
    use super::*;
    use crate::runtime::state::model::config::RuntimeConfig;
    use std::net::{Ipv4Addr, TcpListener};
    use std::time::Duration;

    #[test]
    fn fresh_group_exchanges_a_real_client_hello_with_the_selected_origin() {
        let host = "lab.example";
        let cert = rcgen::generate_simple_self_signed(vec![host.into()]).unwrap();
        let cfg = rustls::ServerConfig::builder_with_provider(rustls::crypto::aws_lc_rs::default_provider().into())
            .with_protocol_versions(&[&rustls::version::TLS13])
            .unwrap()
            .with_no_client_auth()
            .with_single_cert(
                vec![cert.cert.der().clone()],
                rustls::pki_types::PrivatePkcs8KeyDer::from(cert.signing_key.serialize_der()).into(),
            )
            .unwrap();
        let origin = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
        let target = origin.local_addr().unwrap();
        let worker = std::thread::spawn(move || {
            let (mut stream, _) = origin.accept().unwrap();
            stream.set_read_timeout(Some(Duration::from_secs(3))).unwrap();
            let mut server = rustls::ServerConnection::new(Arc::new(cfg)).unwrap();
            while server.server_name().is_none() {
                assert!(server.read_tls(&mut stream).unwrap() > 0);
                server.process_new_packets().unwrap();
            }
            server.write_tls(&mut stream).unwrap();
            server.server_name().map(str::to_owned)
        });
        let state = RuntimeState::test(RuntimeConfig::default());
        let unavailable = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap().local_addr().unwrap();
        let result = HostRecheck(state).check_learned_targets(
            host,
            &[unavailable, target],
            Instant::now() + Duration::from_secs(3),
        );
        assert_eq!(result.unwrap(), 0);
        assert_eq!(worker.join().unwrap().as_deref(), Some(host));
    }
}
