use std::fmt;
use std::io;
use std::net::IpAddr;
use std::os::fd::RawFd;
use std::sync::Arc;

use ripdpi_tls_profiles::OutboundEchConfig;
use ripdpi_vless::addons::{FlowParseError, VlessFlow};
use ripdpi_vless::config::{VlessRealityConfig, parse_uuid};
use tokio::io::{AsyncRead, AsyncWrite};

const DEFAULT_XMUX_MAX_CONNECTIONS: usize = 8;
const DEFAULT_XMUX_MAX_CONCURRENT_STREAMS: usize = 32;

pub trait AsyncIo: AsyncRead + AsyncWrite + Unpin + Send {}
impl<T> AsyncIo for T where T: AsyncRead + AsyncWrite + Unpin + Send {}

#[derive(Clone)]
pub enum XhttpSocketProtector {
    Vpn(Arc<dyn ripdpi_native_protect::ProtectCallback>),
    Custom(Arc<dyn Fn(RawFd) -> io::Result<()> + Send + Sync>),
}

impl XhttpSocketProtector {
    pub fn new<P>(protect: P) -> Self
    where
        P: Fn(RawFd) -> io::Result<()> + Send + Sync + 'static,
    {
        Self::Custom(Arc::new(protect))
    }

    pub(crate) fn protect(&self, fd: RawFd) -> io::Result<()> {
        match self {
            Self::Vpn(protector) => protector.protect(fd),
            Self::Custom(protect) => protect(fd),
        }
    }
}

impl fmt::Debug for XhttpSocketProtector {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str("XhttpSocketProtector(..)")
    }
}

/// xHTTP transport protocol mode (xray-core `Config.mode`).
///
/// Upstream selects `stream-up`, `packet-up`, or `stream-one`, with `auto`
/// choosing a mode. `stream-down` names the GET download leg; a separate
/// endpoint uses `downloadSettings`. This crate implements all three modes;
/// separate download endpoints are unsupported.
///
/// `Default` resolves to [`Self::StreamUp`] so existing callers — and
/// any Kotlin/JNI binding that has not yet been taught about the mode
/// selector — keep their historical wire shape.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum XhttpProtocolMode {
    /// Two requests per session: GET (download) + POST (upload). xray's
    /// historical default and the only mode this crate shipped with.
    #[default]
    StreamUp,
    /// Single bidirectional HTTP/2 request — request body carries the
    /// upload stream, response body carries the download stream, no
    /// session id is embedded in the URL. Matches xray-core's REALITY
    /// default in `transport/internet/splithttp/dialer.go`.
    StreamOne,
    /// One long-lived GET (download) plus bounded, seq-numbered POSTs
    /// `{path}/{session}/{seq}` (upload). xray-core's TLS `auto` choice.
    PacketUp,
}

impl XhttpProtocolMode {
    /// Resolve the xray `mode` string without a separate download endpoint,
    /// as xray-core `splithttp/dialer.go` `Dial` does: auto is stream-one
    /// with REALITY and packet-up otherwise.
    pub fn parse(value: &str, is_reality: bool) -> Result<Self, ProtocolModeParseError> {
        match value.trim() {
            "" | "auto" if is_reality => Ok(Self::StreamOne),
            "" | "auto" | "packet-up" => Ok(Self::PacketUp),
            "stream-up" => Ok(Self::StreamUp),
            "stream-one" => Ok(Self::StreamOne),
            other => Err(ProtocolModeParseError(other.to_owned())),
        }
    }
}

#[derive(Clone, PartialEq, Eq)]
pub struct ProtocolModeParseError(pub String);

impl fmt::Debug for ProtocolModeParseError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        fmt::Display::fmt(self, f)
    }
}

impl fmt::Display for ProtocolModeParseError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str("unsupported xHTTP mode; use 'auto', 'packet-up', 'stream-up' or 'stream-one'")
    }
}

impl std::error::Error for ProtocolModeParseError {}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FinalmaskConfig {
    pub r#type: String,
    pub header_hex: String,
    pub trailer_hex: String,
    pub rand_range: String,
    pub sudoku_seed: String,
    pub fragment_packets: i32,
    pub fragment_min_bytes: i32,
    pub fragment_max_bytes: i32,
}

impl FinalmaskConfig {
    /// Validate active mask parameters without building codec or transport state.
    pub fn validate(&self) -> io::Result<()> {
        match self.r#type.trim() {
            "" | "off" => {}
            "header_custom" => {
                if self.header_hex.trim().is_empty() && self.trailer_hex.trim().is_empty() {
                    return Err(io::Error::new(
                        io::ErrorKind::InvalidInput,
                        "finalmask header_custom requires header or trailer hex",
                    ));
                }
                for (label, value) in [("headerHex", &self.header_hex), ("trailerHex", &self.trailer_hex)] {
                    let value = value.trim();
                    if value.len() % 2 != 0 || !value.bytes().all(|byte| byte.is_ascii_hexdigit()) {
                        return Err(io::Error::new(
                            io::ErrorKind::InvalidInput,
                            format!("finalmask header_custom {label} must be a valid even-length hex string"),
                        ));
                    }
                }
                parse_finalmask_rand_range(&self.rand_range)?;
            }
            "noise" => {
                if parse_finalmask_rand_range(&self.rand_range)?.is_none() {
                    return Err(io::Error::new(
                        io::ErrorKind::InvalidInput,
                        "finalmask noise requires randRange in min-max format",
                    ));
                }
            }
            "fragment" => {
                if !(1..=16).contains(&self.fragment_packets) {
                    return Err(io::Error::new(
                        io::ErrorKind::InvalidInput,
                        "finalmask fragmentPackets must be between 1 and 16",
                    ));
                }
                if self.fragment_min_bytes <= 0 {
                    return Err(io::Error::new(
                        io::ErrorKind::InvalidInput,
                        "finalmask fragmentMinBytes must be positive",
                    ));
                }
                if self.fragment_max_bytes <= 0 || self.fragment_min_bytes > self.fragment_max_bytes {
                    return Err(io::Error::new(
                        io::ErrorKind::InvalidInput,
                        "finalmask fragmentMaxBytes must be positive and at least fragmentMinBytes",
                    ));
                }
            }
            "sudoku" => {
                if self.sudoku_seed.trim().is_empty() {
                    return Err(io::Error::new(io::ErrorKind::InvalidInput, "finalmask sudoku requires sudoku_seed"));
                }
            }
            other => {
                return Err(io::Error::new(io::ErrorKind::InvalidInput, format!("unsupported finalmask type {other}")));
            }
        }
        Ok(())
    }
}

impl Default for FinalmaskConfig {
    fn default() -> Self {
        Self {
            r#type: "off".to_string(),
            header_hex: String::new(),
            trailer_hex: String::new(),
            rand_range: String::new(),
            sudoku_seed: String::new(),
            fragment_packets: 0,
            fragment_min_bytes: 0,
            fragment_max_bytes: 0,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct XmuxConfig {
    pub max_connections: usize,
    pub max_concurrent_streams: usize,
}

impl Default for XmuxConfig {
    fn default() -> Self {
        Self {
            max_connections: DEFAULT_XMUX_MAX_CONNECTIONS,
            max_concurrent_streams: DEFAULT_XMUX_MAX_CONCURRENT_STREAMS,
        }
    }
}

#[derive(Debug, Clone)]
pub struct XhttpRealityConfig {
    pub vless: VlessRealityConfig,
    pub path: String,
    pub host: Option<String>,
    pub bind_ip: Option<IpAddr>,
    pub socket_protector: Option<XhttpSocketProtector>,
    pub xmux: XmuxConfig,
    pub finalmask: FinalmaskConfig,
    /// xHTTP protocol mode. Defaults to [`XhttpProtocolMode::StreamUp`].
    pub protocol_mode: XhttpProtocolMode,
}

#[derive(Debug, Clone)]
pub struct XhttpTlsConfig {
    pub server: String,
    pub port: u16,
    pub server_name: String,
    pub uuid: [u8; 16],
    pub path: String,
    pub host: Option<String>,
    pub bind_ip: Option<IpAddr>,
    pub socket_protector: Option<XhttpSocketProtector>,
    pub tls_fingerprint_profile: String,
    pub xmux: XmuxConfig,
    pub finalmask: FinalmaskConfig,
    /// VLESS flow negotiated inside the xHTTP tunnel. Defaults to
    /// [`VlessFlow::None`]: Xray does not accept XTLS Vision over xHTTP.
    pub flow: VlessFlow,
    /// xHTTP protocol mode. Defaults to [`XhttpProtocolMode::StreamUp`].
    pub protocol_mode: XhttpProtocolMode,
    /// Optional ECH config for owned xHTTP TLS outbounds.
    pub ech_config: Option<OutboundEchConfig>,
    /// Optional ordered post-quantum KEM group override (e.g.
    /// `["X25519MLKEM768", "X25519", "P256"]`). When `Some`, it replaces the
    /// profile's static curve list before the connector is built. `None`
    /// (default) keeps the profile's curve template.
    pub kem_groups: Option<Vec<String>>,
}

impl XhttpTlsConfig {
    pub fn from_strings(
        server: &str,
        port: i32,
        server_name: &str,
        uuid: &str,
        path: &str,
        host: &str,
        tls_fingerprint_profile: &str,
    ) -> Result<Self, ConfigError> {
        let port = u16::try_from(port).map_err(|_| ConfigError::InvalidPort(port))?;
        Ok(Self {
            server: server.to_owned(),
            port,
            server_name: server_name.to_owned(),
            uuid: parse_uuid(uuid).ok_or_else(|| ConfigError::InvalidUuid(uuid.to_owned()))?,
            path: normalize_path(path),
            host: if host.trim().is_empty() { None } else { Some(host.trim().to_owned()) },
            bind_ip: None,
            socket_protector: None,
            tls_fingerprint_profile: tls_fingerprint_profile.to_owned(),
            xmux: XmuxConfig::default(),
            finalmask: FinalmaskConfig::default(),
            flow: VlessFlow::None,
            protocol_mode: XhttpProtocolMode::default(),
            ech_config: None,
            kem_groups: None,
        })
    }

    /// Override the post-quantum KEM group order for this connection (builder
    /// style). When set, the ordered list (e.g.
    /// `["X25519MLKEM768", "X25519", "P256"]`) replaces the profile's curve
    /// template before the connector is built.
    #[must_use]
    pub fn with_kem_groups(mut self, kem_groups: Vec<String>) -> Self {
        self.kem_groups = Some(kem_groups);
        self
    }

    /// Replace the flow selection (builder style). The default is
    /// [`VlessFlow::None`].
    pub fn with_flow(mut self, flow: VlessFlow) -> Self {
        self.flow = flow;
        self
    }

    /// Parse a flow identifier (`xtls-rprx-vision`,
    /// `xtls-rprx-vision-udp443`, or `""` / `"none"` / `"off"` for no
    /// flow) and attach it.
    pub fn with_flow_str(self, flow: &str) -> Result<Self, ConfigError> {
        let parsed = VlessFlow::parse(flow)?;
        Ok(self.with_flow(parsed))
    }

    /// Replace the xHTTP protocol mode (builder style). The default is
    /// [`XhttpProtocolMode::StreamUp`] for historical back-compatibility.
    pub fn with_protocol_mode(mut self, mode: XhttpProtocolMode) -> Self {
        self.protocol_mode = mode;
        self
    }

    /// Parse a TLS mode; `auto` resolves to `packet-up`.
    pub fn with_protocol_mode_str(self, mode: &str) -> Result<Self, ConfigError> {
        let parsed = XhttpProtocolMode::parse(mode, false)?;
        Ok(self.with_protocol_mode(parsed))
    }

    pub fn with_ech_config(mut self, ech_config: OutboundEchConfig) -> Self {
        self.ech_config = Some(ech_config);
        self
    }

    pub fn with_socket_protector<P>(mut self, protector: P) -> Self
    where
        P: Fn(RawFd) -> io::Result<()> + Send + Sync + 'static,
    {
        self.socket_protector = Some(XhttpSocketProtector::new(protector));
        self
    }
}

pub enum ConfigError {
    InvalidUuid(String),
    InvalidPort(i32),
    InvalidFlow(FlowParseError),
    InvalidProtocolMode(ProtocolModeParseError),
}

impl fmt::Debug for ConfigError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        fmt::Display::fmt(self, f)
    }
}

impl fmt::Display for ConfigError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::InvalidUuid(_) => f.write_str("invalid UUID"),
            Self::InvalidPort(port) => write!(f, "invalid port: {port}"),
            Self::InvalidFlow(error) => write!(f, "invalid flow: {error}"),
            Self::InvalidProtocolMode(error) => write!(f, "invalid xHTTP mode: {error}"),
        }
    }
}

impl std::error::Error for ConfigError {
    fn source(&self) -> Option<&(dyn std::error::Error + 'static)> {
        match self {
            Self::InvalidFlow(error) => Some(error),
            Self::InvalidProtocolMode(error) => Some(error),
            _ => None,
        }
    }
}

impl From<FlowParseError> for ConfigError {
    fn from(value: FlowParseError) -> Self {
        Self::InvalidFlow(value)
    }
}

impl From<ProtocolModeParseError> for ConfigError {
    fn from(value: ProtocolModeParseError) -> Self {
        Self::InvalidProtocolMode(value)
    }
}

#[derive(Debug, Clone)]
pub(crate) enum XhttpMode {
    Reality(XhttpRealityConfig),
    Tls(XhttpTlsConfig),
}

pub(crate) fn normalize_path(path: &str) -> String {
    if path.starts_with('/') { path.to_owned() } else { format!("/{path}") }
}

/// Largest random prelude a profile may request. Each new carrier allocates
/// and fills this many bytes, so an imported profile cannot make the engine
/// allocate gigabytes per connection.
const MAX_RAND_RANGE_BYTES: usize = 16 * 1024;

pub(crate) fn parse_finalmask_rand_range(value: &str) -> io::Result<Option<(usize, usize)>> {
    let trimmed = value.trim();
    if trimmed.is_empty() {
        return Ok(None);
    }
    let (min_raw, max_raw) = trimmed
        .split_once('-')
        .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "finalmask randRange must use min-max format"))?;
    let min = min_raw.trim().parse::<usize>().map_err(|error| {
        io::Error::new(io::ErrorKind::InvalidInput, format!("invalid finalmask randRange minimum: {error}"))
    })?;
    let max = max_raw.trim().parse::<usize>().map_err(|error| {
        io::Error::new(io::ErrorKind::InvalidInput, format!("invalid finalmask randRange maximum: {error}"))
    })?;
    if min > max {
        return Err(io::Error::new(io::ErrorKind::InvalidInput, "finalmask randRange minimum must not exceed maximum"));
    }
    if max > MAX_RAND_RANGE_BYTES {
        return Err(io::Error::new(
            io::ErrorKind::InvalidInput,
            format!("finalmask randRange maximum must not exceed {MAX_RAND_RANGE_BYTES} bytes"),
        ));
    }
    Ok(Some((min, max)))
}

#[cfg(test)]
mod tests {
    use super::*;

    const RFC_UUID_BYTES: [u8; 16] =
        [0x55, 0x0e, 0x84, 0x00, 0xe2, 0x9b, 0x41, 0xd4, 0xa7, 0x16, 0x44, 0x66, 0x55, 0x44, 0x00, 0x00];

    #[test]
    fn protocol_mode_error_does_not_echo_supplied_mode() {
        let supplied = "fixture-mode-value";
        let error = ProtocolModeParseError(supplied.to_owned());

        let display = error.to_string();
        let debug = format!("{error:?}");

        assert!(!display.contains(supplied), "Display output exposes supplied mode");
        assert!(!debug.contains(supplied), "Debug output exposes supplied mode");
    }

    #[test]
    fn config_errors_do_not_echo_supplied_values() {
        let uuid = "550e8400-e29b-41d4-a716-supplied000000";
        let mode = "fixture-mode-value";
        let cases = [
            (ConfigError::InvalidUuid(uuid.to_owned()), uuid),
            (ConfigError::InvalidProtocolMode(ProtocolModeParseError(mode.to_owned())), mode),
        ];

        for (error, supplied) in cases {
            let display = error.to_string();
            let debug = format!("{error:?}");
            assert!(!display.contains(supplied), "Display output exposes supplied value");
            assert!(!debug.contains(supplied), "Debug output exposes supplied value");
        }
    }
    #[test]
    fn uuid_parser_rejects_invalid_forms() {
        for value in [
            "-550e8400e29b41d4a716446655440000",
            "550e8400e-29b-41d4-a716-446655440000",
            "550e8400--e29b-41d4-a716-446655440000",
            "urn:uuid:550e8400-e29b-41d4-a716-446655440000",
            "{550e8400-e29b-41d4-a716-446655440000}",
            " 550e8400-e29b-41d4-a716-446655440000 ",
            "",
            "550e8400e29b41d4a71644665544000",
            "550e8400-e29b-41d4-a716-44665544000g",
            "550e8400-e29b-41d4-a716-44665544000é",
        ] {
            assert!(parse_uuid(value).is_none(), "unsupported UUID syntax must fail");
        }
    }

    #[test]
    fn uuid_parser_accepts_supported_forms() {
        for value in [
            "550e8400-e29b-41d4-a716-446655440000",
            "550e8400e29b41d4a716446655440000",
            "550E8400-E29b-41D4-a716-446655440000",
            "550E8400E29b41D4a716446655440000",
        ] {
            assert_eq!(parse_uuid(value).expect("supported UUID"), RFC_UUID_BYTES);
        }
    }
}
