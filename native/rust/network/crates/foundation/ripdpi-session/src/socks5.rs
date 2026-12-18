use std::net::{IpAddr, Ipv6Addr, SocketAddr};

use crate::types::{
    ClientRequest, NameResolver, S_ATP_I4, S_ATP_I6, S_ATP_ID, S_ATP_RESOLVED_ID, S_CMD_AUDP, S_CMD_CONN, S_ER_ATP,
    S_ER_CMD, S_ER_GEN, S_ER_HOST, S_SIZE_I4, S_SIZE_I6, S_SIZE_ID, SessionConfig, SessionError, SocketType,
    TargetAddr, read_be_u16,
};

impl ClientRequest {
    pub fn parse_socks5(
        buffer: &[u8],
        socket_type: SocketType,
        config: SessionConfig,
        resolver: &dyn NameResolver,
    ) -> Result<ClientRequest, SessionError> {
        if buffer.len() < 4 || buffer[0] != 0x05 || buffer[2] != 0 {
            return Err(SessionError::socks5(S_ER_GEN));
        }
        let atyp = buffer[3];
        let (target, offset) = match atyp {
            S_ATP_I4 => {
                if buffer.len() < S_SIZE_I4 {
                    return Err(SessionError::socks5(S_ER_GEN));
                }
                let ip = std::net::Ipv4Addr::new(buffer[4], buffer[5], buffer[6], buffer[7]);
                (TargetAddr { addr: SocketAddr::new(IpAddr::V4(ip), 0), host: None }, S_SIZE_I4)
            }
            S_ATP_ID => {
                let name_len = *buffer.get(4).ok_or_else(|| SessionError::socks5(S_ER_GEN))? as usize;
                let offset = name_len + S_SIZE_ID;
                if buffer.len() < offset {
                    return Err(SessionError::socks5(S_ER_GEN));
                }
                if !config.resolve {
                    return Err(SessionError::socks5(S_ER_ATP));
                }
                if name_len == 0 {
                    return Err(SessionError::socks5(S_ER_HOST));
                }
                let domain =
                    std::str::from_utf8(&buffer[5..5 + name_len]).map_err(|_| SessionError::socks5(S_ER_HOST))?;
                let resolved = resolver.resolve(domain, socket_type).ok_or_else(|| SessionError::socks5(S_ER_HOST))?;
                (TargetAddr { addr: SocketAddr::new(resolved.ip(), 0), host: Some(domain.to_string()) }, offset)
            }
            S_ATP_RESOLVED_ID => parse_resolved_domain_target(buffer)?,
            S_ATP_I6 => {
                if !config.ipv6 {
                    return Err(SessionError::socks5(S_ER_ATP));
                }
                if buffer.len() < S_SIZE_I6 {
                    return Err(SessionError::socks5(S_ER_GEN));
                }
                let mut raw = [0u8; 16];
                raw.copy_from_slice(&buffer[4..20]);
                (TargetAddr { addr: SocketAddr::new(IpAddr::V6(Ipv6Addr::from(raw)), 0), host: None }, S_SIZE_I6)
            }
            _ => return Err(SessionError::socks5(S_ER_ATP)),
        };
        let port = read_be_u16(buffer, offset - 2).ok_or_else(|| SessionError::socks5(S_ER_GEN))?;
        let target = TargetAddr { addr: SocketAddr::new(target.addr.ip(), port), host: target.host };
        match buffer[1] {
            S_CMD_CONN => Ok(ClientRequest::Socks5Connect(target)),
            S_CMD_AUDP if socket_type == SocketType::Datagram => Ok(ClientRequest::Socks5UdpAssociate(target)),
            S_CMD_AUDP => Ok(ClientRequest::Socks5UdpAssociate(target)),
            _ => Err(SessionError::socks5(S_ER_CMD)),
        }
    }
}

fn parse_resolved_domain_target(buffer: &[u8]) -> Result<(TargetAddr, usize), SessionError> {
    let name_len = *buffer.get(4).ok_or_else(|| SessionError::socks5(S_ER_GEN))? as usize;
    if name_len == 0 {
        return Err(SessionError::socks5(S_ER_HOST));
    }
    let host_end = 5 + name_len;
    let domain = std::str::from_utf8(buffer.get(5..host_end).ok_or_else(|| SessionError::socks5(S_ER_GEN))?)
        .map_err(|_| SessionError::socks5(S_ER_HOST))?;
    let ip_type = *buffer.get(host_end).ok_or_else(|| SessionError::socks5(S_ER_GEN))?;
    let (ip, offset) = match ip_type {
        S_ATP_I4 => {
            let raw = buffer.get(host_end + 1..host_end + 5).ok_or_else(|| SessionError::socks5(S_ER_GEN))?;
            (IpAddr::V4(std::net::Ipv4Addr::new(raw[0], raw[1], raw[2], raw[3])), host_end + 7)
        }
        S_ATP_I6 => {
            let raw = buffer.get(host_end + 1..host_end + 17).ok_or_else(|| SessionError::socks5(S_ER_GEN))?;
            let mut octets = [0; 16];
            octets.copy_from_slice(raw);
            (IpAddr::V6(Ipv6Addr::from(octets)), host_end + 19)
        }
        _ => return Err(SessionError::socks5(S_ER_ATP)),
    };
    Ok((TargetAddr { addr: SocketAddr::new(ip, 0), host: Some(domain.to_ascii_lowercase()) }, offset))
}

#[cfg(test)]
mod tests {
    use std::net::{IpAddr, Ipv6Addr, SocketAddr};

    use crate::{
        ClientRequest, S_ATP_I4, S_ATP_I6, S_ATP_ID, S_CMD_AUDP, S_CMD_BIND, S_CMD_CONN, S_ER_ATP, S_ER_CMD, S_ER_GEN,
        S_ER_HOST, S_VER5, SessionConfig, SocketType, TargetAddr,
    };

    use super::*;

    fn resolver(host: &str, socket_type: SocketType) -> Option<SocketAddr> {
        match (host, socket_type) {
            ("example.com", SocketType::Stream) => Some(SocketAddr::from(([198, 51, 100, 10], 0))),
            ("example.net", SocketType::Datagram) => Some(SocketAddr::from(([198, 51, 100, 20], 0))),
            _ => None,
        }
    }

    #[test]
    fn malformed_header_is_rejected_before_domain_resolution() {
        for (version, reserved) in [(4, 0), (5, 255)] {
            let request = [version, 1, reserved, 3, 3, b'a', b'.', b'b', 0, 80];
            let resolver = |_: &str, _: SocketType| -> Option<SocketAddr> {
                panic!("malformed headers must not resolve a domain")
            };
            let error = ClientRequest::parse_socks5(&request, SocketType::Stream, SessionConfig::default(), &resolver)
                .expect_err("malformed header must fail");
            assert_eq!(error.code, S_ER_GEN);
        }
    }

    #[test]
    fn parse_socks5_request_resolves_domains_for_datagram_mode() {
        let mut request = vec![S_VER5, S_CMD_AUDP, 0, S_ATP_ID, 11];
        request.extend_from_slice(b"example.net");
        request.extend_from_slice(&8080u16.to_be_bytes());

        let parsed = ClientRequest::parse_socks5(&request, SocketType::Datagram, SessionConfig::default(), &resolver)
            .expect("parse socks5");

        assert_eq!(
            parsed,
            ClientRequest::Socks5UdpAssociate(TargetAddr {
                addr: SocketAddr::from(([198, 51, 100, 20], 8080)),
                host: Some("example.net".to_string()),
            })
        );
    }

    #[test]
    fn parse_private_resolved_domain_preserves_pinned_ip_without_resolver() {
        let mut request = vec![S_VER5, S_CMD_CONN, 0, S_ATP_RESOLVED_ID, 11];
        request.extend_from_slice(b"example.com");
        request.extend_from_slice(&[S_ATP_I4, 203, 0, 113, 9]);
        request.extend_from_slice(&443u16.to_be_bytes());
        let panic_resolver = |_: &str, _: SocketType| -> Option<SocketAddr> { panic!("resolver must not run") };

        let parsed =
            ClientRequest::parse_socks5(&request, SocketType::Stream, SessionConfig::default(), &panic_resolver)
                .expect("resolved domain request");

        assert_eq!(
            parsed,
            ClientRequest::Socks5Connect(TargetAddr {
                addr: SocketAddr::from(([203, 0, 113, 9], 443)),
                host: Some("example.com".to_string()),
            })
        );
    }

    #[test]
    fn parse_socks5_request_ipv6_address_type() {
        let mut request = vec![S_VER5, S_CMD_CONN, 0, S_ATP_I6];
        let mut ipv6_bytes = [0u8; 16];
        ipv6_bytes[15] = 1;
        request.extend_from_slice(&ipv6_bytes);
        request.extend_from_slice(&443u16.to_be_bytes());

        let parsed = ClientRequest::parse_socks5(&request, SocketType::Stream, SessionConfig::default(), &resolver)
            .expect("parse socks5 ipv6");

        let expected_ip = IpAddr::V6(Ipv6Addr::new(0, 0, 0, 0, 0, 0, 0, 1));
        assert_eq!(
            parsed,
            ClientRequest::Socks5Connect(TargetAddr { addr: SocketAddr::new(expected_ip, 443), host: None })
        );
    }

    #[test]
    fn parse_socks5_request_ipv6_rejected_when_disabled() {
        let mut request = vec![S_VER5, S_CMD_CONN, 0, S_ATP_I6];
        let ipv6_bytes = [0u8; 16];
        request.extend_from_slice(&ipv6_bytes);
        request.extend_from_slice(&443u16.to_be_bytes());

        let config = SessionConfig { resolve: true, ipv6: false };
        let result = ClientRequest::parse_socks5(&request, SocketType::Stream, config, &resolver);
        assert!(result.is_err());
        assert_eq!(result.unwrap_err().code, S_ER_ATP);
    }

    #[test]
    fn parse_socks5_request_too_short() {
        let result = ClientRequest::parse_socks5(
            &[0x05, 0x01, 0, 0x01],
            SocketType::Stream,
            SessionConfig::default(),
            &resolver,
        );
        assert!(result.is_err());
        assert_eq!(result.unwrap_err().code, S_ER_GEN);
    }

    #[test]
    fn parse_socks5_request_ipv4_connect() {
        let mut request = vec![S_VER5, S_CMD_CONN, 0, S_ATP_I4, 192, 168, 1, 1];
        request.extend_from_slice(&443u16.to_be_bytes());

        let parsed = ClientRequest::parse_socks5(&request, SocketType::Stream, SessionConfig::default(), &resolver)
            .expect("parse socks5 ipv4");

        assert_eq!(
            parsed,
            ClientRequest::Socks5Connect(TargetAddr { addr: SocketAddr::from(([192, 168, 1, 1], 443)), host: None })
        );
    }

    #[test]
    fn parse_socks5_request_domain_resolve_disabled() {
        let mut request = vec![S_VER5, S_CMD_CONN, 0, S_ATP_ID, 11];
        request.extend_from_slice(b"example.com");
        request.extend_from_slice(&443u16.to_be_bytes());

        let config = SessionConfig { resolve: false, ipv6: true };
        let result = ClientRequest::parse_socks5(&request, SocketType::Stream, config, &resolver);
        assert!(result.is_err());
        assert_eq!(result.unwrap_err().code, S_ER_ATP);
    }

    #[test]
    fn parse_socks5_request_empty_domain() {
        let mut request = vec![S_VER5, S_CMD_CONN, 0, S_ATP_ID, 0];
        request.extend_from_slice(&443u16.to_be_bytes());

        let result = ClientRequest::parse_socks5(&request, SocketType::Stream, SessionConfig::default(), &resolver);
        assert!(result.is_err());
        assert_eq!(result.unwrap_err().code, S_ER_HOST);
    }

    #[test]
    fn parse_socks5_request_accepts_short_absolute_domain() {
        let request = [5, 1, 0, 3, 2, b'a', b'.', 0x01, 0xbb];
        let resolver = |host: &str, _: SocketType| (host == "a.").then_some(SocketAddr::from(([127, 0, 0, 1], 0)));
        let parsed = ClientRequest::parse_socks5(&request, SocketType::Stream, SessionConfig::default(), &resolver)
            .expect("short absolute domain");
        assert_eq!(
            parsed,
            ClientRequest::Socks5Connect(TargetAddr {
                addr: SocketAddr::from(([127, 0, 0, 1], 443)),
                host: Some("a.".to_string()),
            })
        );
    }

    #[test]
    fn parse_socks5_request_unresolvable_domain() {
        let domain = b"unknown.xyz";
        let mut request = vec![S_VER5, S_CMD_CONN, 0, S_ATP_ID, domain.len() as u8];
        request.extend_from_slice(domain);
        request.extend_from_slice(&443u16.to_be_bytes());

        let result = ClientRequest::parse_socks5(&request, SocketType::Stream, SessionConfig::default(), &resolver);
        assert!(result.is_err());
        assert_eq!(result.unwrap_err().code, S_ER_HOST);
    }

    #[test]
    fn truncated_known_addresses_are_rejected() {
        let requests: &[&[u8]] = &[
            &[5, 1, 0, 1, 127, 0, 0, 1, 0, 80],
            &[5, 1, 0, 4, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 80],
            &[5, 1, 0, 3, 3, b'a', b'.', b'b', 0, 80],
            &[5, 1, 0, 5, 1, b'a', 1, 127, 0, 0, 1, 0, 80],
        ];
        for request in requests {
            for end in 0..request.len() {
                assert!(
                    ClientRequest::parse_socks5(
                        &request[..end],
                        SocketType::Stream,
                        SessionConfig::default(),
                        &resolver
                    )
                    .is_err(),
                    "truncated request {request:?} at {end} must fail"
                );
            }
        }
    }

    #[test]
    fn unsupported_address_header_is_rejected_without_an_address_body() {
        let error = ClientRequest::parse_socks5(&[5, 1, 0, 9], SocketType::Stream, SessionConfig::default(), &resolver)
            .expect_err("unknown address type must not require a body");
        assert_eq!(error.code, S_ER_ATP);
    }

    #[test]
    fn parse_socks5_request_unknown_address_type() {
        let request = vec![S_VER5, S_CMD_CONN, 0, 0xff, 0, 0, 0, 0, 0, 0];
        let result = ClientRequest::parse_socks5(&request, SocketType::Stream, SessionConfig::default(), &resolver);
        assert!(result.is_err());
        assert_eq!(result.unwrap_err().code, S_ER_ATP);
    }

    #[test]
    fn parse_socks5_request_unsupported_command() {
        let mut request = vec![S_VER5, S_CMD_BIND, 0, S_ATP_I4, 1, 2, 3, 4];
        request.extend_from_slice(&80u16.to_be_bytes());

        let result = ClientRequest::parse_socks5(&request, SocketType::Stream, SessionConfig::default(), &resolver);
        assert!(result.is_err());
        assert_eq!(result.unwrap_err().code, S_ER_CMD);
    }

    #[test]
    fn parse_socks5_request_udp_associate_with_stream_socket() {
        let mut request = vec![S_VER5, S_CMD_AUDP, 0, S_ATP_I4, 0, 0, 0, 0];
        request.extend_from_slice(&0u16.to_be_bytes());

        let parsed = ClientRequest::parse_socks5(&request, SocketType::Stream, SessionConfig::default(), &resolver)
            .expect("udp assoc with stream");
        assert!(matches!(parsed, ClientRequest::Socks5UdpAssociate(_)));
    }
}
