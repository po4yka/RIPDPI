pub fn set_outbound_ttl(stream: &std::net::TcpStream, ttl: u8) -> std::io::Result<()> {
    if stream.peer_addr()?.ip().to_canonical().is_ipv4() {
        stream.set_ttl(u32::from(ttl))
    } else {
        socket2::SockRef::from(stream).set_unicast_hops_v6(u32::from(ttl))
    }
}

pub fn set_abortive_close(stream: &std::net::TcpStream) -> std::io::Result<()> {
    socket2::SockRef::from(stream).set_linger(Some(std::time::Duration::ZERO))
}

#[cfg(any(target_os = "linux", target_os = "android"))]
pub fn get_local_socket_ttl(stream: &std::net::TcpStream) -> Option<u8> {
    if !stream.peer_addr().ok()?.is_ipv4() {
        return None;
    }
    stream.ttl().ok().and_then(|ttl| u8::try_from(ttl).ok()).filter(|ttl| *ttl > 0)
}

#[cfg(not(any(target_os = "linux", target_os = "android")))]
pub fn get_local_socket_ttl(_stream: &std::net::TcpStream) -> Option<u8> {
    None
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::net::{Ipv4Addr, Ipv6Addr, TcpListener, TcpStream};

    #[test]
    fn pure_ipv6_connection_has_no_ipv4_ttl() {
        let listener = TcpListener::bind((Ipv6Addr::LOCALHOST, 0)).unwrap();
        let stream = TcpStream::connect(listener.local_addr().unwrap()).unwrap();
        let (_peer, _) = listener.accept().unwrap();
        assert_eq!(get_local_socket_ttl(&stream), None);
    }

    #[test]
    fn ipv4_socket_ttl_uses_the_local_value() {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
        let stream = TcpStream::connect(listener.local_addr().unwrap()).unwrap();
        let (peer, _) = listener.accept().unwrap();
        stream.set_ttl(33).unwrap();
        peer.set_ttl(77).unwrap();
        if cfg!(any(target_os = "linux", target_os = "android")) {
            assert_eq!(get_local_socket_ttl(&stream), Some(33));
        } else {
            assert_eq!(get_local_socket_ttl(&stream), None);
        }
    }

    #[test]
    fn outbound_ttl_setter_uses_the_peer_family() {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
        let stream = TcpStream::connect(listener.local_addr().unwrap()).unwrap();
        set_outbound_ttl(&stream, 7).unwrap();
        assert_eq!(stream.ttl().unwrap(), 7);

        let listener = TcpListener::bind((Ipv6Addr::LOCALHOST, 0)).unwrap();
        let stream = TcpStream::connect(listener.local_addr().unwrap()).unwrap();
        set_outbound_ttl(&stream, 9).unwrap();
        assert_eq!(socket2::SockRef::from(&stream).unicast_hops_v6().unwrap(), 9);
    }

    #[test]
    fn abortive_close_resets_the_peer() {
        use std::io::Read;
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
        let stream = TcpStream::connect(listener.local_addr().unwrap()).unwrap();
        let (mut peer, _) = listener.accept().unwrap();
        set_abortive_close(&stream).unwrap();
        drop(stream);
        let error = peer.read(&mut [0; 1]).unwrap_err();
        assert_eq!(error.kind(), std::io::ErrorKind::ConnectionReset);
    }
}
