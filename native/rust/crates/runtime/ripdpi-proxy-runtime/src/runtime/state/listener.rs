use super::*;

#[derive(Clone)]
pub(super) struct ListenerContext {
    settings: ListenerSettings,
    binding: Option<ListenerBinding>,
    active_clients: Arc<AtomicUsize>,
    active_tcp_sockets: ActiveSocketRegistry,
    active_upstream_tcp_sockets: ActiveSocketRegistry,
}

impl ListenerContext {
    pub(super) fn new(settings: ListenerSettings) -> Self {
        Self {
            settings,
            binding: None,
            active_clients: Arc::new(AtomicUsize::new(0)),
            active_tcp_sockets: ActiveSocketRegistry::default(),
            active_upstream_tcp_sockets: ActiveSocketRegistry::default(),
        }
    }
}

#[derive(Clone, Copy)]
enum ListenerBinding {
    Tcp { addr: SocketAddr, ipv6_only: bool },
    Unix,
}

fn same_local_address(local: SocketAddr, target: SocketAddr) -> bool {
    if local.ip().to_canonical() != target.ip().to_canonical() {
        return false;
    }
    match (local, target) {
        (SocketAddr::V6(local), SocketAddr::V6(target)) if local.ip().is_unicast_link_local() => {
            local.scope_id() == 0 || target.scope_id() == 0 || local.scope_id() == target.scope_id()
        }
        _ => true,
    }
}

/// The bind sends no traffic and retains the target's IPv6 interface scope.
fn is_local_address(mut addr: SocketAddr) -> bool {
    addr.set_port(0);
    UdpSocket::bind(addr).is_ok()
}

#[derive(Default)]
struct ActiveSocketRegistryState {
    next_id: u64,
    sockets: BTreeMap<u64, ClientStream>,
}

#[derive(Clone, Default)]
pub(in crate::runtime) struct ActiveSocketRegistry {
    inner: std::sync::Arc<std::sync::Mutex<ActiveSocketRegistryState>>,
}

impl ActiveSocketRegistry {
    fn register(&self, owned: ClientStream) -> io::Result<ActiveSocketGuard> {
        let mut state = self.inner.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
        let id = state.next_id;
        state.next_id = state.next_id.checked_add(1).ok_or_else(|| io::Error::other("active socket id exhausted"))?;
        state.sockets.insert(id, owned);
        Ok(ActiveSocketGuard { id, registry: self.clone() })
    }

    fn shutdown_all(&self) {
        let state = self.inner.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
        for socket in state.sockets.values() {
            // On macOS, Both can fail after peer FIN without stopping a blocked write.
            let _ = socket.shutdown(std::net::Shutdown::Write);
            let _ = socket.shutdown(std::net::Shutdown::Read);
        }
    }

    #[cfg(test)]
    fn len(&self) -> usize {
        self.inner.lock().unwrap_or_else(std::sync::PoisonError::into_inner).sockets.len()
    }
}

pub(in crate::runtime) struct ActiveSocketGuard {
    id: u64,
    registry: ActiveSocketRegistry,
}

impl Drop for ActiveSocketGuard {
    fn drop(&mut self) {
        let mut state = self.registry.inner.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
        state.sockets.remove(&self.id);
    }
}

impl RuntimeState {
    pub(in crate::runtime) fn set_listener_binding(&mut self, addr: SocketAddr, ipv6_only: bool) {
        self.listener.binding = Some(ListenerBinding::Tcp { addr, ipv6_only });
    }
    pub(in crate::runtime) fn set_unix_listener_binding(&mut self) {
        self.listener.binding = Some(ListenerBinding::Unix);
    }
    pub(in crate::runtime) fn listener_is_unix(&self) -> bool {
        matches!(self.listener.binding, Some(ListenerBinding::Unix))
    }
    pub(in crate::runtime) fn listener_bound_to_loopback(&self) -> bool {
        match self.listener.binding {
            Some(ListenerBinding::Unix) => true,
            Some(ListenerBinding::Tcp { addr, .. }) => addr.ip().to_canonical().is_loopback(),
            None => self.listener.settings.bind_addr.ip().to_canonical().is_loopback(),
        }
    }
    pub(in crate::runtime) fn listener_covers_target(&self, local: SocketAddr, target: SocketAddr) -> bool {
        let (bind_addr, ipv6_only) = match self.listener.binding {
            Some(ListenerBinding::Tcp { addr, ipv6_only }) => (addr, ipv6_only),
            Some(ListenerBinding::Unix) => return false,
            None => (local, false),
        };
        if target.port() != bind_addr.port() {
            return false;
        }
        let bind_ip = bind_addr.ip().to_canonical();
        let target_ip = target.ip().to_canonical();
        let family_covered = match bind_ip {
            IpAddr::V4(_) => target_ip.is_ipv4(),
            IpAddr::V6(bind_ip) => target_ip.is_ipv6() || (bind_ip.is_unspecified() && !ipv6_only),
        };
        if !family_covered {
            return false;
        }
        if same_local_address(local, target) || target_ip.is_unspecified() {
            return true;
        }
        bind_ip.is_unspecified() && is_local_address(target)
    }
    pub(in crate::runtime) fn reject_listener_target(&self, target: SocketAddr) -> io::Result<()> {
        let local = match self.listener.binding {
            Some(ListenerBinding::Tcp { addr, .. }) => addr,
            Some(ListenerBinding::Unix) => return Ok(()),
            None => self.listener.settings.bind_addr,
        };
        if self.listener_covers_target(local, target) {
            return Err(io::Error::new(io::ErrorKind::PermissionDenied, "proxy target is the proxy listener itself"));
        }
        Ok(())
    }
    pub(in crate::runtime) fn resolved_domain_targets_allowed(&self) -> bool {
        self.listener_bound_to_loopback()
            && (self.listener_is_unix() || self.listener.settings.bind_addr.port() == 0)
            && self.proxy_auth_token().is_some()
    }
    pub(in crate::runtime) fn listener_client_capacity(&self) -> usize {
        self.listener.settings.client_capacity
    }
    pub(in crate::runtime) fn listener_route_group_count(&self) -> usize {
        self.listener.settings.route_group_count
    }
    pub(in crate::runtime) fn acquire_client_slot(&self, client_capacity: usize) -> Option<ClientSlotGuard> {
        ClientSlotGuard::acquire(self.listener.active_clients.clone(), client_capacity)
    }
    pub(in crate::runtime) fn register_active_client_socket(
        &self,
        socket: &ClientStream,
    ) -> io::Result<ActiveSocketGuard> {
        self.listener.active_tcp_sockets.register(socket.try_clone()?)
    }
    pub(in crate::runtime) fn register_active_tcp_socket(&self, socket: &TcpStream) -> io::Result<ActiveSocketGuard> {
        self.listener.active_tcp_sockets.register(ClientStream::Tcp(socket.try_clone()?))
    }
    /// Keeps the upstream half cancellable while a connection handler owns it.
    /// The registry stores only duplicated descriptors, never endpoint data.
    pub(in crate::runtime) fn register_active_upstream_tcp_socket(
        &self,
        socket: &TcpStream,
    ) -> io::Result<ActiveSocketGuard> {
        self.listener.active_upstream_tcp_sockets.register(ClientStream::Tcp(socket.try_clone()?))
    }
    pub(in crate::runtime) fn shutdown_active_tcp_sockets(&self) {
        self.listener.active_tcp_sockets.shutdown_all();
        self.listener.active_upstream_tcp_sockets.shutdown_all();
    }

    #[cfg(test)]
    pub(in crate::runtime) fn active_upstream_socket_count(&self) -> usize {
        self.listener.active_upstream_tcp_sockets.len()
    }
    pub(in crate::runtime) fn note_listener_started(
        &self,
        bind_addr: ListenerAddress,
        max_clients: usize,
        group_count: usize,
    ) {
        if let Some(telemetry) = self.control.telemetry() {
            telemetry.on_listener_started(bind_addr, max_clients, group_count);
        }
    }
    pub(in crate::runtime) fn note_listener_stopped(&self) {
        if let Some(telemetry) = self.control.telemetry() {
            telemetry.on_listener_stopped();
        }
    }
    pub(in crate::runtime) fn note_client_slot_exhausted(&self) {
        if let Some(telemetry) = self.control.telemetry() {
            telemetry.on_client_slot_exhausted();
        }
    }
    pub(in crate::runtime) fn note_client_accepted(&self) {
        if let Some(telemetry) = self.control.telemetry() {
            telemetry.on_client_accepted();
        }
    }
    pub(in crate::runtime) fn note_client_finished(&self) {
        if let Some(telemetry) = self.control.telemetry() {
            telemetry.on_client_finished();
        }
    }
    pub(in crate::runtime) fn note_client_error(&self, error: &io::Error) {
        if let Some(telemetry) = self.control.telemetry() {
            telemetry.on_client_error(error);
        }
    }
}

pub(in crate::runtime) struct ClientSlotGuard {
    active: Arc<AtomicUsize>,
}

impl ClientSlotGuard {
    pub(in crate::runtime) fn acquire(active: Arc<AtomicUsize>, limit: usize) -> Option<Self> {
        loop {
            let current = active.load(Ordering::Relaxed);
            if current >= limit {
                return None;
            }
            if active.compare_exchange(current, current + 1, Ordering::AcqRel, Ordering::Relaxed).is_ok() {
                return Some(Self { active });
            }
        }
    }
}

impl Drop for ClientSlotGuard {
    fn drop(&mut self) {
        self.active.fetch_sub(1, Ordering::AcqRel);
    }
}

pub(in crate::runtime) fn close_rejected_client(client: &ClientStream) {
    if let ClientStream::Tcp(tcp) = client {
        ripdpi_proxy_runtime_adapter::platform::listener::close_rejected_client(tcp);
    }
}

pub(in crate::runtime) fn is_device_local_target_for(peer_ip: IpAddr, target_ip: IpAddr) -> bool {
    if peer_ip.to_canonical().is_loopback() {
        return false;
    }
    match target_ip.to_canonical() {
        IpAddr::V4(ip) => ip.is_loopback() || ip.is_unspecified() || ip.is_link_local(),
        IpAddr::V6(ip) => ip.is_loopback() || ip.is_unspecified() || ip.is_unicast_link_local(),
    }
}

#[cfg(test)]
mod tests {
    use std::io::Read;
    use std::net::{Ipv4Addr, SocketAddr, SocketAddrV6, TcpListener, TcpStream};
    use std::time::Duration;

    use ripdpi_proxy_runtime_adapter::model::config::RuntimeConfig;
    use socket2::{Domain, Protocol, SockAddr, Socket, Type};

    use super::RuntimeState;

    #[test]
    fn actual_mapped_listener_has_loopback_identity() {
        let socket = Socket::new(Domain::IPV6, Type::STREAM, Some(Protocol::TCP)).expect("create mapped listener");
        socket.set_only_v6(false).expect("allow mapped IPv4 bind");
        let addr: SocketAddr = "[::ffff:127.0.0.1]:0".parse().expect("mapped bind address");
        socket.bind(&SockAddr::from(addr)).expect("bind mapped listener");
        socket.listen(1).expect("listen on mapped address");
        let listener: TcpListener = socket.into();
        let (addr, ipv6_only) = ripdpi_proxy_runtime_adapter::platform::listener::tcp_listener_binding(&listener)
            .expect("read actual listener binding");
        let mut config = RuntimeConfig::default();
        config.network.listen.listen_ip = std::net::Ipv6Addr::UNSPECIFIED.into();
        let mut state = RuntimeState::test(config);
        state.set_listener_binding(addr, ipv6_only);

        assert!(state.listener_bound_to_loopback(), "actual mapped bind is a loopback identity");
    }

    #[test]
    fn unix_listener_has_no_ip_endpoint_to_loop_back_to() {
        let mut state = RuntimeState::test(RuntimeConfig::default());
        let configured = state.listener.settings.bind_addr;
        assert!(state.reject_listener_target(configured).is_err(), "a TCP listener rejects its own address");

        state.set_unix_listener_binding();

        assert!(state.reject_listener_target(configured).is_ok());
        assert!(state.listener_bound_to_loopback());
    }

    #[test]
    fn exact_scoped_listener_keeps_interface_zones_distinct() {
        let ip = "fe80::1".parse().expect("link-local address");
        let local = SocketAddr::V6(SocketAddrV6::new(ip, 1080, 0, 42));
        let mut state = RuntimeState::test(RuntimeConfig::default());
        state.set_listener_binding(local, true);

        let same_zone = SocketAddr::V6(SocketAddrV6::new(ip, 1080, 123, 42));
        let other_zone = SocketAddr::V6(SocketAddrV6::new(ip, 1080, 0, 43));
        assert!(state.listener_covers_target(local, same_zone), "flow info does not select another listener");
        assert!(!state.listener_covers_target(local, other_zone), "another interface is a separate endpoint");
    }

    #[test]
    fn forced_shutdown_closes_tracked_upstream_socket() {
        let state = RuntimeState::test(RuntimeConfig::default());
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind upstream pair");
        let mut peer = TcpStream::connect(listener.local_addr().expect("listener address")).expect("connect peer");
        let (upstream, _) = listener.accept().expect("accept upstream");
        let _guard = state.register_active_upstream_tcp_socket(&upstream).expect("register upstream");

        assert_eq!(state.active_upstream_socket_count(), 1);
        state.shutdown_active_tcp_sockets();

        peer.set_read_timeout(Some(Duration::from_secs(1))).expect("set peer timeout");
        let mut byte = [0_u8; 1];
        assert_eq!(peer.read(&mut byte).unwrap_or(0), 0, "forced shutdown must close upstream socket");
    }
}
