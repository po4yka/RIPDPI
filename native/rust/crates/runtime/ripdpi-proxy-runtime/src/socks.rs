use ripdpi_proxy_runtime_adapter::model::config::UpstreamSocksAuth;
use ripdpi_proxy_runtime_adapter::model::session::{
    S_ATP_I4, S_ATP_I6, S_ATP_ID, S_ATP_RESOLVED_ID, S_AUTH_BAD, S_AUTH_NONE, S_AUTH_USERPASS, S_ER_CONN, S_ER_GEN,
    S_ER_HOST, S_ER_NET, S_VER5,
};
use std::io::{self, Read, Write};
const UPSTREAM_SOCKS_USERPASS_VERSION: u8 = 0x01;
#[derive(Debug)]
struct UpstreamSocksReplyError(u8);

impl std::fmt::Display for UpstreamSocksReplyError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(formatter, "upstream SOCKS CONNECT failed with REP={:#04x}", self.0)
    }
}

impl std::error::Error for UpstreamSocksReplyError {}

pub(crate) fn negotiate_upstream_socks_auth<S: Read + Write>(
    stream: &mut S,
    auth: Option<&UpstreamSocksAuth>,
) -> io::Result<()> {
    let method = if auth.is_some() { S_AUTH_USERPASS } else { S_AUTH_NONE };
    stream.write_all(&[S_VER5, 1, method])?;
    let mut selected = [0u8; 2];
    stream.read_exact(&mut selected)?;
    if selected != [S_VER5, method] {
        return Err(io::Error::new(io::ErrorKind::PermissionDenied, "upstream socks auth failed"));
    }
    let Some(auth) = auth else {
        return Ok(());
    };
    let field_len = |value: &str| {
        u8::try_from(value.len())
            .ok()
            .filter(|len| *len > 0)
            .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "upstream socks credential length"))
    };
    let username_len = field_len(&auth.username)?;
    let password_len = field_len(&auth.password)?;
    let mut request = Vec::with_capacity(3 + auth.username.len() + auth.password.len());
    request.extend_from_slice(&[UPSTREAM_SOCKS_USERPASS_VERSION, username_len]);
    request.extend_from_slice(auth.username.as_bytes());
    request.push(password_len);
    request.extend_from_slice(auth.password.as_bytes());
    stream.write_all(&request)?;
    let mut status = [0u8; 2];
    stream.read_exact(&mut status)?;
    if status != [UPSTREAM_SOCKS_USERPASS_VERSION, 0x00] {
        return Err(io::Error::new(io::ErrorKind::PermissionDenied, "upstream socks auth failed"));
    }
    Ok(())
}
pub(crate) fn upstream_socks_connect_succeeded(reply: &[u8]) -> bool {
    reply.first().copied() == Some(S_VER5) && reply.get(1) == Some(&0) && reply.get(2) == Some(&0)
}
pub(crate) fn upstream_socks_connect_error(reply: &[u8]) -> io::Error {
    let code = reply.get(1).copied().unwrap_or(S_ER_GEN);
    if reply.first().copied() != Some(S_VER5) || reply.get(2) != Some(&0) || !(1..=8).contains(&code) {
        return io::Error::new(io::ErrorKind::InvalidData, "invalid upstream SOCKS CONNECT reply");
    }
    let kind = match code {
        2 => io::ErrorKind::PermissionDenied,
        3 => io::ErrorKind::NetworkUnreachable,
        4 => io::ErrorKind::HostUnreachable,
        5 => io::ErrorKind::ConnectionRefused,
        _ => io::ErrorKind::Other,
    };
    io::Error::new(kind, UpstreamSocksReplyError(code))
}
pub(crate) fn socks5_reply_code_for_error(error: &io::Error) -> u8 {
    error
        .get_ref()
        .and_then(|source| source.downcast_ref::<UpstreamSocksReplyError>())
        .map_or_else(|| socks5_reply_code_for_kind(error.kind()), |reply| reply.0)
}
pub(crate) fn socks5_reply_code_for_kind(kind: io::ErrorKind) -> u8 {
    match kind {
        io::ErrorKind::ConnectionRefused => S_ER_CONN,
        io::ErrorKind::HostUnreachable => S_ER_HOST,
        io::ErrorKind::NetworkUnreachable => S_ER_NET,
        _ => S_ER_GEN,
    }
}
pub(crate) fn socks5_auth_selection(auth_token: Option<&str>, methods: &[u8]) -> ([u8; 2], bool) {
    let method = if auth_token.is_some() {
        if methods.contains(&S_AUTH_USERPASS) { S_AUTH_USERPASS } else { S_AUTH_BAD }
    } else if methods.contains(&S_AUTH_NONE) {
        S_AUTH_NONE
    } else {
        S_AUTH_BAD
    };
    ([S_VER5, method], method != S_AUTH_BAD)
}
pub(crate) fn is_socks5_version(version: u8) -> bool {
    version == S_VER5
}
pub(crate) fn socks5_fixed_address_tail_len(address_type: u8) -> Option<usize> {
    match address_type {
        S_ATP_I4 => Some(6),
        S_ATP_I6 => Some(18),
        _ => None,
    }
}
pub(crate) fn is_socks5_domain_address_type(address_type: u8) -> bool {
    address_type == S_ATP_ID
}
pub(crate) fn is_socks5_resolved_domain_address_type(address_type: u8) -> bool {
    address_type == S_ATP_RESOLVED_ID
}
