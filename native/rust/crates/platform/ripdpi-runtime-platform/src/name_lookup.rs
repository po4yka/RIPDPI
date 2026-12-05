use std::ffi::CString;
use std::net::{IpAddr, Ipv6Addr, SocketAddr, SocketAddrV6};

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum AddressFamily {
    Any,
    Ipv4,
    Ipv6,
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum LookupError {
    NoName,
    Failed,
}

pub fn lookup_host(
    host: &str,
    port: u16,
    family: AddressFamily,
    configured_only: bool,
) -> Result<Vec<SocketAddr>, LookupError> {
    let c_host = CString::new(host).map_err(|_| LookupError::Failed)?;
    let hints = libc::addrinfo {
        ai_flags: if configured_only { libc::AI_ADDRCONFIG } else { 0 },
        ai_family: match family {
            AddressFamily::Any => libc::AF_UNSPEC,
            AddressFamily::Ipv4 => libc::AF_INET,
            AddressFamily::Ipv6 => libc::AF_INET6,
        },
        ai_socktype: libc::SOCK_STREAM,
        ai_protocol: 0,
        ai_addrlen: 0,
        ai_canonname: std::ptr::null_mut(),
        ai_addr: std::ptr::null_mut(),
        ai_next: std::ptr::null_mut(),
    };
    let mut list: *mut libc::addrinfo = std::ptr::null_mut();
    // SAFETY: `c_host` is NUL-terminated, a null service is allowed, and `hints` and `list` are
    // valid for the duration of the call.
    let code = unsafe { libc::getaddrinfo(c_host.as_ptr(), std::ptr::null(), &hints, &mut list) };
    if code != 0 {
        return Err(classify_gai_code(code));
    }
    let mut addresses = Vec::new();
    let mut entry = list.cast_const();
    while !entry.is_null() {
        // SAFETY: `entry` is a node of the list getaddrinfo returned; it lives until freeaddrinfo.
        let info = unsafe { &*entry };
        // SAFETY: getaddrinfo sets `ai_addr` to `ai_addrlen` readable bytes (or null).
        if let Some(address) = unsafe { socket_addr_from(info.ai_addr, info.ai_addrlen, port) } {
            addresses.push(address);
        }
        entry = info.ai_next;
    }
    // SAFETY: `list` came from a successful getaddrinfo, and no reference into it outlives this.
    unsafe { libc::freeaddrinfo(list) };
    Ok(addresses)
}

pub fn interface_index(name: &str) -> Option<u32> {
    let c_name = CString::new(name).ok()?;
    // SAFETY: `c_name` is NUL-terminated and outlives the call.
    let index = unsafe { libc::if_nametoindex(c_name.as_ptr()) };
    (index != 0).then_some(index)
}

fn classify_gai_code(code: libc::c_int) -> LookupError {
    if code == libc::EAI_NONAME { LookupError::NoName } else { LookupError::Failed }
}

/// # Safety
///
/// `address` must be null or point to `len` readable bytes that hold a socket address.
unsafe fn socket_addr_from(address: *const libc::sockaddr, len: libc::socklen_t, port: u16) -> Option<SocketAddr> {
    if address.is_null() {
        return None;
    }
    let len = usize::try_from(len).ok()?;
    // SAFETY: the caller guarantees a readable socket address; `sa_family` is its leading field.
    let family = i32::from(unsafe { (*address).sa_family });
    if family == libc::AF_INET && len >= std::mem::size_of::<libc::sockaddr_in>() {
        // SAFETY: the family and length say `address` holds a `sockaddr_in`.
        let v4 = unsafe { address.cast::<libc::sockaddr_in>().read_unaligned() };
        Some(SocketAddr::new(IpAddr::V4(u32::from_be(v4.sin_addr.s_addr).into()), port))
    } else if family == libc::AF_INET6 && len >= std::mem::size_of::<libc::sockaddr_in6>() {
        // SAFETY: the family and length say `address` holds a `sockaddr_in6`.
        let v6 = unsafe { address.cast::<libc::sockaddr_in6>().read_unaligned() };
        let ip = Ipv6Addr::from(v6.sin6_addr.s6_addr);
        Some(SocketAddr::V6(SocketAddrV6::new(ip, port, v6.sin6_flowinfo, v6.sin6_scope_id)))
    } else {
        None
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_the_eai_noname_code_is_no_name() {
        assert_eq!(classify_gai_code(libc::EAI_NONAME), LookupError::NoName);
        for code in [libc::EAI_NODATA, libc::EAI_AGAIN, libc::EAI_FAIL] {
            assert_eq!(classify_gai_code(code), LookupError::Failed, "getaddrinfo code {code}");
        }
    }

    #[test]
    fn localhost_resolves_to_loopback_with_the_port() {
        let addresses = lookup_host("localhost", 443, AddressFamily::Ipv4, false).expect("resolve localhost");
        assert!(!addresses.is_empty());
        assert!(addresses.iter().all(|address| address.ip().is_loopback() && address.port() == 443), "{addresses:?}");
    }

    #[test]
    fn a_host_with_a_nul_byte_fails_without_a_query() {
        assert_eq!(lookup_host("bad\0host", 80, AddressFamily::Any, false), Err(LookupError::Failed));
        assert_eq!(interface_index("bad\0name"), None);
    }
}
