fn udp_bind_random_port(addr: Option<IpAddr>) -> io::Result<Socket> {
    if let Some(addr) = addr {
        let sock_addr = SocketAddr::new(addr, 0);
        let socket = Socket::new(Domain::for_address(sock_addr), Type::DGRAM, None)?;
        socket.bind(&sock_addr.into())?;
        Ok(socket)
    } else {
        const V4_UNSPEC: SocketAddr = SocketAddr::new(IpAddr::V4(Ipv4Addr::UNSPECIFIED), 0);
        Socket::new(Domain::IPV6, Type::DGRAM, None)
            .and_then(|socket| socket.set_only_v6(false).map(|_| socket))
            .and_then(|socket| bind_dual_stack_random_port(&socket).map(|_| socket))
            .or_else(|_| {
                Socket::new(Domain::IPV4, Type::DGRAM, None)
                    .and_then(|socket| socket.bind(&V4_UNSPEC.into()).map(|_| socket))
            })
    }
    .and_then(|socket| socket.set_nonblocking(true).map(|_| socket))
}

fn bind_dual_stack_random_port(socket: &Socket) -> io::Result<()> {
    const V6_UNSPEC: SocketAddr = SocketAddr::new(IpAddr::V6(Ipv6Addr::UNSPECIFIED), 0);
    #[cfg(target_vendor = "apple")]
    for _ in 0..DARWIN_PORT_RESERVATION_ATTEMPTS {
        let Ok(reservation) = Socket::new(Domain::IPV4, Type::DGRAM, None) else { break };
        let unspecified_v4 = SocketAddr::new(IpAddr::V4(Ipv4Addr::UNSPECIFIED), 0);
        let Some(port) = reservation
            .bind(&unspecified_v4.into())
            .and_then(|()| reservation.local_addr())
            .ok()
            .and_then(|addr| addr.as_socket())
            .map(|addr| addr.port())
        else {
            break;
        };
        match socket.bind(&SocketAddr::new(V6_UNSPEC.ip(), port).into()) {
            Err(error) if error.kind() == io::ErrorKind::AddrInUse => {}
            result => return result,
        }
    }
    socket.bind(&V6_UNSPEC.into())
}

#[cfg(target_vendor = "apple")]
const DARWIN_PORT_RESERVATION_ATTEMPTS: usize = 8;

/// Handle the associate command by running a UDP proxy until the connection is done.
/// `control_peer_ip` must come from the authenticated TCP control connection.
/// The request's DST.ADDR and DST.PORT constrain the UDP sender when concrete.
/// This low-level API relies on its caller to bound setup time.
///
/// # Cancel safety:
/// NOT cancel-safe: cancellation ends the association; close any borrowed control stream.
pub async fn run_udp_proxy<T: AsyncRead + AsyncWrite + Unpin>(
    proto: Socks5ServerProtocol<T, states::CommandRead>,
    addr: &TargetAddr,
    control_peer_ip: IpAddr,
    peer_bind_ip: Option<IpAddr>,
    reply_ip: IpAddr,
    outbound_bind_ip: Option<IpAddr>,
) -> Result<T, SocksServerError> {
    run_udp_proxy_until(proto, addr, control_peer_ip, peer_bind_ip, reply_ip, outbound_bind_ip, None).await
}

/// # Cancel safety:
/// NOT cancel-safe: cancellation ends setup or association; close any borrowed control stream.
async fn run_udp_proxy_until<T: AsyncRead + AsyncWrite + Unpin>(
    proto: Socks5ServerProtocol<T, states::CommandRead>,
    addr: &TargetAddr,
    control_peer_ip: IpAddr,
    peer_bind_ip: Option<IpAddr>,
    reply_ip: IpAddr,
    outbound_bind_ip: Option<IpAddr>,
    deadline: Option<tokio::time::Instant>,
) -> Result<T, SocksServerError> {
    let source = UdpSourceConstraint::new(control_peer_ip, addr);
    run_udp_proxy_custom(proto, peer_bind_ip, reply_ip, deadline, move |inbound| async move {
        let outbound = udp_bind_random_port(outbound_bind_ip).err_when("binding outbound udp socket")?;

        transfer_udp_with_source(inbound, outbound, source).await
    })
    .await
}

/// Handle the associate command by running a UDP proxy until the connection is done.
///
/// This version allows passing in a custom transfer function while reusing the initialization code.
///
/// # Cancel safety:
/// NOT cancel-safe: cancellation drops setup or association sockets; close any borrowed stream.
pub(crate) async fn run_udp_proxy_custom<T, F, R>(
    proto: Socks5ServerProtocol<T, states::CommandRead>,
    peer_bind_ip: Option<IpAddr>,
    reply_ip: IpAddr,
    deadline: Option<tokio::time::Instant>,
    transfer: F,
) -> Result<T, SocksServerError>
where
    T: AsyncRead + AsyncWrite + Unpin,
    F: FnOnce(Socket) -> R,
    R: Future<Output = Result<(), SocksServerError>>,
{
    let setup = async {
        // By default, listen on a UDP6 socket, so that the client can connect
        // to it with either IPv4 or IPv6.
        let peer_sock = try_notify!(proto, udp_bind_random_port(peer_bind_ip).err_when("binding client udp socket"));

        let peer_addr = try_notify!(proto, peer_sock.local_addr().err_when("getting peer's local addr"));

        let reply_port = peer_addr.as_socket().ok_or(SocksServerError::Bug("addr not IP"))?.port();

        // Respect the pre-populated reply IP address.
        let inner = proto.reply_success(SocketAddr::new(reply_ip, reply_port)).await?;

        Ok((inner, peer_sock))
    };
    let (mut inner, peer_sock) = match deadline {
        Some(deadline) => request_until(deadline, setup).await?,
        None => setup.await?,
    };

    let udp_fut = transfer(peer_sock);
    let tcp_fut = wait_on_tcp(&mut inner);
    match try_join!(udp_fut, tcp_fut) {
        Ok(_) => warn!("unreachable"),
        Err(SocksServerError::EOF) => debug!("EOF on controlling TCP stream, closed UDP proxy"),
        Err(_) => warn!("SOCKS UDP proxy ended with an error"),
    }
    Ok(inner)
}

#[derive(Clone, Copy)]
struct UdpSourceConstraint {
    control_peer_ip: IpAddr,
    declared_ip: Option<IpAddr>,
    declared_port: Option<u16>,
}

impl UdpSourceConstraint {
    fn new(control_peer_ip: IpAddr, declared: &TargetAddr) -> Self {
        let (declared_ip, port) = match declared {
            TargetAddr::Ip(addr) => (Some(addr.ip()).filter(|ip| !ip.is_unspecified()), addr.port()),
            // A domain is not a verifiable source IP without a DNS lookup.
            TargetAddr::Domain(_, port) => (None, *port),
        };
        Self { control_peer_ip, declared_ip, declared_port: (port != 0).then_some(port) }
    }

    fn allows(self, source: SocketAddr) -> bool {
        same_peer_ip(source.ip(), self.control_peer_ip)
            && self.declared_ip.is_none_or(|ip| same_peer_ip(source.ip(), ip))
            && self.declared_port.is_none_or(|port| source.port() == port)
    }
}

/// Wait until a TCP stream (that's not supposed to receive anything) closes.
///
/// This is intended for cancelling the `transfer_udp` task.
pub async fn wait_on_tcp<I>(stream: &mut I) -> Result<(), SocksServerError>
where
    I: AsyncRead + Unpin,
{
    let mut buf = [0; 1];
    match stream.read(&mut buf).await {
        Ok(0) => Err(SocksServerError::EOF),
        Ok(_) => Err(SocksServerError::UnexpectedUdpControlGarbage(buf[0])),
        Err(err) => Err(err).err_when("waiting on UDP control stream"),
    }
}

async fn handle_udp_request(
    inbound: &UdpSocket,
    outbound: &UdpSocket,
    outbound_v6: bool,
    source: UdpSourceConstraint,
    buf: &mut [u8],
) -> Result<(), SocksServerError> {
    let (size, client_addr) = inbound.recv_from(buf).await.err_when("udp receiving from")?;
    debug!("SOCKS UDP request received");
    if !source.allows(client_addr) {
        return Ok(());
    }
    // Check the already pinned association before DNS or outbound I/O.
    if let Ok(peer) = inbound.peer_addr()
        && peer != client_addr
    {
        return Ok(());
    }

    let (frag, target_addr, data) = parse_udp_request(&buf[..size]).await?;

    if frag != 0 {
        debug!("Discard UDP frag packets sliently.");
        return Ok(());
    }

    debug!("SOCKS UDP request target_kind={}", target_addr.logging_kind());
    let mut target_addr =
        target_addr.resolve_dns().await?.socket_addr().ok_or(SocksServerError::Bug("unresolved UDP target address"))?;

    if outbound_v6 {
        target_addr.set_ip(match target_addr.ip() {
            std::net::IpAddr::V4(v4) => std::net::IpAddr::V6(v4.to_ipv6_mapped()),
            v6 @ std::net::IpAddr::V6(_) => v6,
        });
    }
    // Lock the relay to the first valid UDP source only after parsing.
    match inbound.peer_addr() {
        Ok(peer) if peer != client_addr => return Ok(()),
        Ok(_) => {}
        Err(error) if error.kind() == io::ErrorKind::NotConnected => {
            inbound.connect(client_addr).await.err_when("connecting udp inbound")?;
        }
        Err(error) => return Err(error).err_when("reading UDP association peer"),
    }
    outbound.send_to(data, target_addr).await.err_when("udp sending to")?;
    Ok(())
}

fn same_peer_ip(source: IpAddr, control: IpAddr) -> bool {
    match (source, control) {
        (IpAddr::V4(v4), IpAddr::V6(v6)) | (IpAddr::V6(v6), IpAddr::V4(v4)) => v6.to_ipv4_mapped() == Some(v4),
        _ => source == control,
    }
}

/// Larger than any UDP payload (65 527 bytes over IPv6), so recv_from never truncates a datagram.
const UDP_RELAY_BUFFER_LEN: usize = 65_535;

async fn handle_udp_requests(
    inbound: &UdpSocket,
    outbound: &UdpSocket,
    source: UdpSourceConstraint,
) -> Result<(), SocksServerError> {
    let mut buf = vec![0u8; UDP_RELAY_BUFFER_LEN];
    let outbound_v6 = outbound.local_addr().err_when("udp outbound local addr")?.is_ipv6();
    loop {
        match handle_udp_request(inbound, outbound, outbound_v6, source, &mut buf).await {
            Ok(_) => trace!("handled udp response"),
            Err(_) => debug!("SOCKS UDP request handling failed"),
        }
    }
}

async fn handle_udp_response(
    inbound: &UdpSocket,
    outbound: &UdpSocket,
    buf: &mut [u8],
) -> Result<(), SocksServerError> {
    let (size, mut remote_addr) = outbound.recv_from(buf).await.err_when("udp receiving from")?;
    debug!("SOCKS UDP response received");

    // Clients don't tend to expect v6-mapped addresses when they connect to v4 ones
    if let std::net::IpAddr::V6(v6) = remote_addr.ip()
        && let Some(v4) = v6.to_ipv4_mapped()
    {
        remote_addr.set_ip(std::net::IpAddr::V4(v4));
    }

    let mut data = new_udp_header(remote_addr)?;
    data.extend_from_slice(&buf[..size]);
    inbound.send(&data).await.err_when("udp sending")?;

    Ok(())
}

async fn handle_udp_responses(inbound: &UdpSocket, outbound: &UdpSocket) -> Result<(), SocksServerError> {
    let mut buf = vec![0u8; UDP_RELAY_BUFFER_LEN];
    loop {
        match handle_udp_response(inbound, outbound, &mut buf).await {
            Ok(_) => trace!("handled udp response"),
            Err(_) => debug!("SOCKS UDP response handling failed"),
        }
    }
}

/// Run a bidirectional UDP SOCKS proxy for a given pair of inbound (SOCKS client) and outbound sockets.
/// `control_peer_ip` must come from the authenticated TCP control connection.
/// A nonzero association DST.PORT restricts the UDP source port. A concrete
/// DST.ADDR restricts its source IP. Each association has its own relay port,
/// so clients sharing an IP remain separate. With DST.PORT=0, a sender from
/// the same IP that knows the relay port can claim the association first.
///
/// # Cancel safety
///
/// NOT cancel-safe: cancellation drops the relay sockets and ends the association.
pub async fn transfer_udp(
    inbound: Socket,
    outbound: Socket,
    control_peer_ip: IpAddr,
    declared: &TargetAddr,
) -> Result<(), SocksServerError> {
    transfer_udp_with_source(inbound, outbound, UdpSourceConstraint::new(control_peer_ip, declared)).await
}

/// # Cancel safety
///
/// NOT cancel-safe: cancellation drops the relay sockets and ends the association.
async fn transfer_udp_with_source(
    inbound: Socket,
    outbound: Socket,
    source: UdpSourceConstraint,
) -> Result<(), SocksServerError> {
    let inbound = UdpSocket::from_std(inbound.into()).err_when("wrapping inbound socket")?;
    let outbound = UdpSocket::from_std(outbound.into()).err_when("wrapping outbound socket")?;
    let req_fut = handle_udp_requests(&inbound, &outbound, source);
    let res_fut = handle_udp_responses(&inbound, &outbound);
    try_join!(req_fut, res_fut).map(|_| ())
}

#[cfg(test)]
mod udp_peer_tests {
    use super::*;

    /// # Cancel safety
    ///
    /// cancel-safe: cancellation drops only local test sockets.
    #[tokio::test(flavor = "current_thread")]
    async fn udp_association_ignores_other_ip_and_locks_first_valid_source() {
        let inbound = UdpSocket::from_std(udp_bind_random_port(None).unwrap().into()).unwrap();
        let outbound = UdpSocket::bind("127.0.0.1:0").await.unwrap();
        let target = UdpSocket::bind("127.0.0.1:0").await.unwrap();
        let rogue = UdpSocket::bind("127.0.0.1:0").await.unwrap();
        let valid = UdpSocket::bind("[::1]:0").await.unwrap();
        let port = inbound.local_addr().unwrap().port();
        let mut request = vec![0, 0, 0, 1, 127, 0, 0, 1];
        request.extend_from_slice(&target.local_addr().unwrap().port().to_be_bytes());
        request.push(b'x');
        let mut buf = [0u8; 128];

        rogue.send_to(&request, (Ipv4Addr::LOCALHOST, port)).await.unwrap();
        let source = UdpSourceConstraint::new(
            IpAddr::V6(Ipv6Addr::LOCALHOST),
            &TargetAddr::Ip(SocketAddr::new(IpAddr::V6(Ipv6Addr::UNSPECIFIED), 0)),
        );
        handle_udp_request(&inbound, &outbound, false, source, &mut buf).await.unwrap();
        assert!(inbound.peer_addr().is_err(), "rogue source must not lock the relay");

        valid.send_to(&request, (Ipv6Addr::LOCALHOST, port)).await.unwrap();
        handle_udp_request(&inbound, &outbound, false, source, &mut buf).await.unwrap();
        assert_eq!(inbound.peer_addr().unwrap(), valid.local_addr().unwrap());
        let mut echoed = [0u8; 1];
        let (size, _) = target.recv_from(&mut echoed).await.unwrap();
        assert_eq!(&echoed[..size], b"x");
    }

    /// # Cancel safety
    ///
    /// cancel-safe: cancellation drops only local test sockets.
    #[tokio::test(flavor = "current_thread")]
    async fn datagrams_above_8_kib_are_relayed_whole_in_both_directions() {
        // Fits the default macOS loopback limit (net.inet.udp.maxdgram 9216) with the SOCKS header.
        let payload: Vec<u8> = (0..9_000u32).map(|index| index as u8).collect();
        let inbound = UdpSocket::bind("127.0.0.1:0").await.unwrap();
        let outbound = UdpSocket::bind("127.0.0.1:0").await.unwrap();
        let target = UdpSocket::bind("127.0.0.1:0").await.unwrap();
        let client = UdpSocket::bind("127.0.0.1:0").await.unwrap();
        let source =
            UdpSourceConstraint::new(IpAddr::V4(Ipv4Addr::LOCALHOST), &TargetAddr::Ip(client.local_addr().unwrap()));
        let mut request = new_udp_header(target.local_addr().unwrap()).unwrap();
        request.extend_from_slice(&payload);
        client.send_to(&request, inbound.local_addr().unwrap()).await.unwrap();

        let mut buf = vec![0u8; 65_535];
        let (size, _) = tokio::select! {
            _ = handle_udp_requests(&inbound, &outbound, source) => unreachable!("request loop never ends"),
            received = target.recv_from(&mut buf) => received.unwrap(),
        };
        assert_eq!(&buf[..size], payload.as_slice());

        target.send_to(&payload, outbound.local_addr().unwrap()).await.unwrap();
        let (size, _) = tokio::select! {
            _ = handle_udp_responses(&inbound, &outbound) => unreachable!("response loop never ends"),
            received = client.recv_from(&mut buf) => received.unwrap(),
        };
        let header = new_udp_header(target.local_addr().unwrap()).unwrap();
        assert_eq!(&buf[..header.len()], header.as_slice());
        assert_eq!(&buf[header.len()..size], payload.as_slice());
    }

    #[cfg(target_vendor = "apple")]
    #[test]
    fn dual_stack_relay_port_is_not_shared_with_an_ipv4_socket() {
        let held: Vec<std::net::UdpSocket> = (0..1_500)
            .map(|index| if index % 2 == 0 { Ipv4Addr::LOCALHOST } else { Ipv4Addr::UNSPECIFIED })
            .map(|ip| std::net::UdpSocket::bind((ip, 0)).unwrap())
            .collect();
        let held_ports: std::collections::HashSet<u16> =
            held.iter().map(|socket| socket.local_addr().unwrap().port()).collect();
        for _ in 0..300 {
            let relay = udp_bind_random_port(None).unwrap();
            let port = relay.local_addr().unwrap().as_socket().unwrap().port();
            assert!(!held_ports.contains(&port), "relay port {port} is already bound by an IPv4 socket");
        }
    }

    #[test]
    fn ipv4_mapped_source_matches_ipv4_control_peer() {
        let v4 = Ipv4Addr::LOCALHOST;
        assert!(same_peer_ip(IpAddr::V6(v4.to_ipv6_mapped()), IpAddr::V4(v4)));
        assert!(!same_peer_ip(IpAddr::V6(Ipv6Addr::LOCALHOST), IpAddr::V4(v4)));
    }

    #[test]
    fn concrete_declared_ip_must_match_udp_source() {
        let control = IpAddr::V4(Ipv4Addr::LOCALHOST);
        let declared = TargetAddr::Ip(SocketAddr::new(IpAddr::V4(Ipv4Addr::new(127, 0, 0, 2)), 1234));
        let source = UdpSourceConstraint::new(control, &declared);
        assert!(!source.allows(SocketAddr::new(control, 1234)));
        assert!(!source.allows(SocketAddr::new(IpAddr::V4(Ipv4Addr::new(127, 0, 0, 2)), 1234)));
    }

    /// # Cancel safety
    ///
    /// cancel-safe: cancellation drops only local test sockets.
    #[tokio::test(flavor = "current_thread")]
    async fn declared_source_port_rejects_same_ip_before_pin_and_forward() {
        let inbound =
            UdpSocket::from_std(udp_bind_random_port(Some(IpAddr::V4(Ipv4Addr::LOCALHOST))).unwrap().into()).unwrap();
        let outbound = UdpSocket::bind("127.0.0.1:0").await.unwrap();
        let target = UdpSocket::bind("127.0.0.1:0").await.unwrap();
        let rogue = UdpSocket::bind("127.0.0.1:0").await.unwrap();
        let valid = UdpSocket::bind("127.0.0.1:0").await.unwrap();
        let declared = TargetAddr::Ip(valid.local_addr().unwrap());
        let source = UdpSourceConstraint::new(IpAddr::V4(Ipv4Addr::LOCALHOST), &declared);
        let mut request = vec![0, 0, 0, 1, 127, 0, 0, 1];
        request.extend_from_slice(&target.local_addr().unwrap().port().to_be_bytes());
        request.push(b'x');
        let mut buf = [0u8; 128];

        rogue.send_to(&request, inbound.local_addr().unwrap()).await.unwrap();
        handle_udp_request(&inbound, &outbound, false, source, &mut buf).await.unwrap();
        assert!(inbound.peer_addr().is_err(), "same-IP wrong-port source must not pin the relay");
        assert!(tokio::time::timeout(Duration::from_millis(20), target.recv_from(&mut buf)).await.is_err());

        valid.send_to(&request, inbound.local_addr().unwrap()).await.unwrap();
        handle_udp_request(&inbound, &outbound, false, source, &mut buf).await.unwrap();
        assert_eq!(inbound.peer_addr().unwrap(), valid.local_addr().unwrap());
        let (size, _) = target.recv_from(&mut buf).await.unwrap();
        assert_eq!(&buf[..size], b"x");
    }
}
