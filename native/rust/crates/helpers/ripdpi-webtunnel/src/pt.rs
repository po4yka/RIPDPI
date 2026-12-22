use std::collections::BTreeMap;
use std::env;
use std::fmt;
use std::future::Future;
use std::io::{self, Read, Write};
use std::net::{SocketAddr, TcpListener, TcpStream};
use std::path::Path;
use std::pin::Pin;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, OnceLock};
use std::thread;
use std::time::{Duration, Instant};

use thiserror::Error;
use tokio::io::{AsyncRead, AsyncWrite};
use tokio::runtime::Runtime;
use tokio::sync::Semaphore;

use crate::bridge_line::{BridgeLineError, WebTunnelBridgeConfig, config_from_options};
use crate::client::connect_webtunnel_async;

const TRANSPORT_NAME: &str = "webtunnel";
const SUPPORTED_MANAGED_VERSION: &str = "1";
const SOCKS_VERSION: u8 = 0x05;
const SOCKS_NO_AUTH: u8 = 0x00;
const SOCKS_USERNAME_PASSWORD: u8 = 0x02;
const SOCKS_NO_ACCEPTABLE_METHODS: u8 = 0xFF;
const SOCKS_CONNECT: u8 = 0x01;
const SOCKS_ATYP_IPV4: u8 = 0x01;
const SOCKS_ATYP_DOMAIN: u8 = 0x03;
const SOCKS_ATYP_IPV6: u8 = 0x04;
const SOCKS_GENERAL_FAILURE: u8 = 0x01;
const RFC1929_VERSION: u8 = 0x01;
/// One deadline for the whole SOCKS greeting, auth and CONNECT request. A
/// per-read timeout alone lets a client that trickles one byte at a time hold
/// a connection slot for minutes.
const SOCKS_HANDSHAKE_TIMEOUT: Duration = Duration::from_secs(10);
const ACCEPT_POLL: Duration = Duration::from_millis(50);
/// Budget for TCP connect, TLS (with the h2 retry) and the HTTP Upgrade.
const BRIDGE_CONNECT_TIMEOUT: Duration = Duration::from_secs(20);
/// Most SOCKS connections served at once. Tor opens a few connections per
/// bridge; a connection past this cap is closed at once instead of costing a
/// thread or task.
const MAX_CONCURRENT_CONNECTIONS: usize = 128;
/// After one direction of a relay ends, the other ends once it moves no byte
/// for this long, so a half-closed flow cannot hold its sockets forever.
const HALF_CLOSE_DRAIN_TIMEOUT: Duration = Duration::from_secs(30);

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ManagedClientEnvironment {
    pub state_location: String,
    pub client_transports: Vec<String>,
    pub exit_on_stdin_close: bool,
}

#[derive(Debug, Error, PartialEq, Eq)]
pub enum PtEnvironmentError {
    #[error("TOR_PT_MANAGED_TRANSPORT_VER is required")]
    MissingManagedTransportVersion,
    #[error("unsupported TOR_PT_MANAGED_TRANSPORT_VER: {0}")]
    UnsupportedManagedTransportVersion(String),
    #[error("TOR_PT_MANAGED_TRANSPORT_VER is malformed")]
    MalformedManagedTransportVersion,
    #[error("TOR_PT_STATE_LOCATION is required")]
    MissingStateLocation,
    #[error("TOR_PT_STATE_LOCATION must be absolute")]
    RelativeStateLocation,
    #[error("TOR_PT_CLIENT_TRANSPORTS is required")]
    MissingClientTransports,
}

#[derive(Debug, Error)]
pub enum PtRuntimeError {
    #[error(transparent)]
    Environment(#[from] PtEnvironmentError),
    #[error("upstream proxies are unsupported")]
    UnsupportedProxy,
    #[error("no valid bridge is configured")]
    InvalidBridge,
    #[error(transparent)]
    Io(#[from] io::Error),
}

#[derive(Debug, Error, PartialEq, Eq)]
pub enum PtArgsError {
    #[error("SOCKS auth arguments must be UTF-8: {0}")]
    InvalidUtf8(String),
    #[error("PT argument is malformed: {0}")]
    MalformedArgument(String),
    #[error("PT argument key must not be empty")]
    EmptyKey,
    #[error("PT argument escape is incomplete")]
    IncompleteEscape,
    #[error(transparent)]
    BridgeLine(#[from] BridgeLineError),
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SocksConnectRequest {
    pub target_host: String,
    pub target_port: u16,
    pub bridge: Option<WebTunnelBridgeConfig>,
}

impl ManagedClientEnvironment {
    pub fn parse(env: &BTreeMap<String, String>) -> Result<Self, PtEnvironmentError> {
        negotiate_managed_version(env)?;
        Self::parse_configuration(env)
    }

    fn parse_configuration(env: &BTreeMap<String, String>) -> Result<Self, PtEnvironmentError> {
        let state_location = required_env(env, "TOR_PT_STATE_LOCATION")?.to_owned();
        if !Path::new(&state_location).is_absolute() {
            return Err(PtEnvironmentError::RelativeStateLocation);
        }
        let client_transports = required_env(env, "TOR_PT_CLIENT_TRANSPORTS")?
            .split(',')
            .map(str::trim)
            .filter(|value| !value.is_empty())
            .map(ToOwned::to_owned)
            .collect::<Vec<_>>();
        if client_transports.is_empty() {
            return Err(PtEnvironmentError::MissingClientTransports);
        }
        let exit_on_stdin_close = env.get("TOR_PT_EXIT_ON_STDIN_CLOSE").is_some_and(|value| value == "1");

        Ok(Self { state_location, client_transports, exit_on_stdin_close })
    }

    fn requests_webtunnel(&self) -> bool {
        self.client_transports.iter().any(|transport| transport == "*" || transport == TRANSPORT_NAME)
    }
}

pub fn pt_client_transcript(config: &ManagedClientEnvironment, listener_addr: SocketAddr) -> Vec<String> {
    let mut lines = vec![format!("VERSION {SUPPORTED_MANAGED_VERSION}")];
    lines.extend(pt_client_methods(config, listener_addr));
    lines
}

fn pt_client_methods(config: &ManagedClientEnvironment, listener_addr: SocketAddr) -> Vec<String> {
    let mut lines = Vec::new();
    if config.requests_webtunnel() {
        lines.push(format!("CMETHOD {TRANSPORT_NAME} socks5 {listener_addr}"));
    }
    lines.push("CMETHODS DONE".to_owned());
    lines
}

pub fn decode_pt_auth_args(username: &[u8], password: &[u8]) -> Result<String, PtArgsError> {
    let mut bytes = Vec::with_capacity(username.len() + password.len());
    bytes.extend_from_slice(username);
    if password != [0x00] {
        bytes.extend_from_slice(password);
    }
    String::from_utf8(bytes).map_err(|error| PtArgsError::InvalidUtf8(error.to_string()))
}

pub fn parse_client_pt_args(raw_args: &str) -> Result<WebTunnelBridgeConfig, PtArgsError> {
    let options = parse_semicolon_arguments(raw_args)?;
    config_from_options(&options).map_err(PtArgsError::from)
}

pub fn run_managed_client_from_env() -> Result<(), PtRuntimeError> {
    let env = env::vars().collect::<BTreeMap<_, _>>();
    let bridge_args = env::args().nth(1).unwrap_or_default();
    run_managed_client(io::stdin(), io::stdout(), &env, &bridge_args)
}

pub fn run_managed_client<R: Read, W: Write>(
    mut stdin: R,
    mut stdout: W,
    env: &BTreeMap<String, String>,
    bridge_args: &str,
) -> Result<(), PtRuntimeError> {
    if let Err(error) = negotiate_managed_version(env) {
        if matches!(error, PtEnvironmentError::UnsupportedManagedTransportVersion(_)) {
            writeln!(stdout, "VERSION-ERROR no-version")?;
        } else {
            writeln!(stdout, "ENV-ERROR {error}")?;
        }
        stdout.flush()?;
        return Err(error.into());
    }
    writeln!(stdout, "VERSION {SUPPORTED_MANAGED_VERSION}")?;
    stdout.flush()?;
    let config = match ManagedClientEnvironment::parse_configuration(env) {
        Ok(config) => config,
        Err(error) => {
            writeln!(stdout, "ENV-ERROR {error}")?;
            stdout.flush()?;
            return Err(error.into());
        }
    };
    if env.contains_key("TOR_PT_PROXY") {
        writeln!(stdout, "PROXY-ERROR upstream proxies are unsupported")?;
        stdout.flush()?;
        return Err(PtRuntimeError::UnsupportedProxy);
    }
    if !config.requests_webtunnel() {
        writeln!(stdout, "CMETHODS DONE")?;
        stdout.flush()?;
        return Ok(());
    }
    let Ok(bridge) = parse_client_pt_args(bridge_args) else {
        writeln!(stdout, "CMETHOD-ERROR {TRANSPORT_NAME} {}", PtRuntimeError::InvalidBridge)?;
        writeln!(stdout, "CMETHODS DONE")?;
        stdout.flush()?;
        return Err(PtRuntimeError::InvalidBridge);
    };
    let (listener, listener_addr) = match initialize_client_listener() {
        Ok(listener) => listener,
        Err(error) => {
            writeln!(stdout, "CMETHOD-ERROR {TRANSPORT_NAME} unable to initialize listener")?;
            writeln!(stdout, "CMETHODS DONE")?;
            stdout.flush()?;
            return Err(error.into());
        }
    };
    for line in pt_client_methods(&config, listener_addr) {
        writeln!(stdout, "{line}")?;
    }
    stdout.flush()?;

    let running = Arc::new(AtomicBool::new(true));
    let accept_running = Arc::clone(&running);
    let accept_thread = thread::spawn(move || accept_loop(listener, accept_running, bridge));
    if config.exit_on_stdin_close {
        let mut discard = [0_u8; 256];
        while stdin.read(&mut discard)? != 0 {}
        running.store(false, Ordering::Release);
    } else {
        loop {
            thread::park_timeout(Duration::from_secs(60));
        }
    }
    accept_thread.join().map_err(|_| io::Error::other("managed client accept thread panicked"))??;
    Ok(())
}

fn initialize_client_listener() -> io::Result<(TcpListener, SocketAddr)> {
    let listener = TcpListener::bind("127.0.0.1:0")?;
    listener.set_nonblocking(true)?;
    let address = listener.local_addr()?;
    // Runtime initialization errors belong to CMETHOD-ERROR, before readiness.
    pt_runtime()?;
    Ok((listener, address))
}

fn negotiate_managed_version(env: &BTreeMap<String, String>) -> Result<(), PtEnvironmentError> {
    let versions = required_env(env, "TOR_PT_MANAGED_TRANSPORT_VER")?;
    if versions.split(',').any(|version| version.is_empty() || !version.bytes().all(|byte| byte.is_ascii_graphic())) {
        return Err(PtEnvironmentError::MalformedManagedTransportVersion);
    }
    if !versions.split(',').any(|version| version == SUPPORTED_MANAGED_VERSION) {
        return Err(PtEnvironmentError::UnsupportedManagedTransportVersion(versions.to_owned()));
    }
    Ok(())
}

fn required_env<'a>(env: &'a BTreeMap<String, String>, key: &'static str) -> Result<&'a str, PtEnvironmentError> {
    env.get(key).map(String::as_str).filter(|value| !value.is_empty()).ok_or(match key {
        "TOR_PT_MANAGED_TRANSPORT_VER" => PtEnvironmentError::MissingManagedTransportVersion,
        "TOR_PT_STATE_LOCATION" => PtEnvironmentError::MissingStateLocation,
        "TOR_PT_CLIENT_TRANSPORTS" => PtEnvironmentError::MissingClientTransports,
        _ => unreachable!("unknown required PT environment key"),
    })
}

fn parse_semicolon_arguments(raw_args: &str) -> Result<BTreeMap<String, String>, PtArgsError> {
    let mut options = BTreeMap::new();
    if raw_args.is_empty() {
        return Ok(options);
    }
    let mut characters = raw_args.chars();
    loop {
        let (key, delimiter) = read_argument_field(&mut characters, &['=', ';'])?;
        if delimiter != Some('=') {
            return Err(PtArgsError::MalformedArgument(key));
        }
        if key.is_empty() {
            return Err(PtArgsError::EmptyKey);
        }
        let (value, delimiter) = read_argument_field(&mut characters, &[';'])?;
        // goptlib Args.Get selects the first value for a repeated key.
        options.entry(key).or_insert(value);
        if delimiter.is_none() {
            return Ok(options);
        }
    }
}

fn read_argument_field(
    characters: &mut std::str::Chars<'_>,
    delimiters: &[char],
) -> Result<(String, Option<char>), PtArgsError> {
    let mut field = String::new();
    while let Some(character) = characters.next() {
        if delimiters.contains(&character) {
            return Ok((field, Some(character)));
        }
        field.push(if character == '\\' { characters.next().ok_or(PtArgsError::IncompleteEscape)? } else { character });
    }
    Ok((field, None))
}

/// The process-wide runtime that serves every PT connection.
fn pt_runtime() -> io::Result<&'static Runtime> {
    static RUNTIME: OnceLock<Runtime> = OnceLock::new();
    if let Some(runtime) = RUNTIME.get() {
        return Ok(runtime);
    }
    let runtime = tokio::runtime::Builder::new_multi_thread()
        .worker_threads(2)
        .thread_name("ripdpi-webtunnel")
        .enable_io()
        .enable_time()
        .build()?;
    // A racing caller may have set it first; the spare runtime is then
    // dropped here, on a thread outside any runtime.
    Ok(RUNTIME.get_or_init(|| runtime))
}

fn accept_loop(listener: TcpListener, running: Arc<AtomicBool>, bridge: WebTunnelBridgeConfig) -> io::Result<()> {
    let runtime = pt_runtime()?;
    let bridge = Arc::new(bridge);
    let slots = Arc::new(Semaphore::new(MAX_CONCURRENT_CONNECTIONS));
    while running.load(Ordering::Acquire) {
        match listener.accept() {
            Ok((stream, _peer)) => {
                // Dropping the stream closes a connection over the cap.
                let Ok(slot) = Arc::clone(&slots).try_acquire_owned() else { continue };
                // The SOCKS parser uses blocking reads with timeouts; on some
                // hosts an accepted socket inherits the listener's
                // non-blocking mode.
                if stream.set_nonblocking(false).is_err() {
                    continue;
                }
                let bridge = Arc::clone(&bridge);
                runtime.spawn(async move {
                    let _slot = slot;
                    let _ = serve_socks_client(stream, bridge).await;
                });
            }
            // Every accept error on the listener this process owns is
            // transient (EMFILE, ENFILE, ENOBUFS, ECONNABORTED, EINTR): wait
            // and retry, as upstream does for temporary errors, instead of
            // dropping a listener the PT keeps advertising.
            Err(_) => thread::sleep(ACCEPT_POLL),
        }
    }
    Ok(())
}

/// Reads the SOCKS request on the blocking pool (the parser uses blocking
/// reads with timeouts), then connects and relays on the runtime.
///
/// # Cancel safety
///
/// cancel-safe: dropping it closes the app stream; a handshake already on the
/// blocking pool ends at its deadline.
async fn serve_socks_client(stream: TcpStream, bridge: Arc<WebTunnelBridgeConfig>) -> io::Result<()> {
    let configured = Arc::clone(&bridge);
    let handshake = tokio::task::spawn_blocking(move || read_socks_handshake(stream, &configured))
        .await
        .map_err(|error| io::Error::other(format!("SOCKS handshake task failed: {error}")))??;
    let Some(stream) = handshake else {
        return Ok(());
    };
    connect_and_relay_async(stream, &bridge).await
}

/// Returns the stream for a CONNECT that names the configured bridge, or `None`
/// after it answered any other request with a SOCKS failure.
/// The whole exchange must finish within [`SOCKS_HANDSHAKE_TIMEOUT`]; on
/// expiry the stream is dropped, which closes it and frees its slot.
fn read_socks_handshake(mut stream: TcpStream, bridge: &WebTunnelBridgeConfig) -> io::Result<Option<TcpStream>> {
    let mut deadline_stream =
        DeadlineStream { stream: &mut stream, deadline: Instant::now() + SOCKS_HANDSHAKE_TIMEOUT };
    let request = read_socks5_request(&mut deadline_stream)?;
    if request.bridge.as_ref() != Some(bridge) {
        write_socks_reply(&mut deadline_stream, SOCKS_GENERAL_FAILURE)?;
        return Ok(None);
    }
    Ok(Some(stream))
}

/// A blocking stream whose every read and write times out at one shared
/// deadline: each call sets the socket timeout to the time that remains.
struct DeadlineStream<'a> {
    stream: &'a mut TcpStream,
    deadline: Instant,
}

impl DeadlineStream<'_> {
    fn remaining(&self) -> io::Result<Duration> {
        let remaining = self.deadline.saturating_duration_since(Instant::now());
        if remaining.is_zero() {
            return Err(io::Error::new(io::ErrorKind::TimedOut, "SOCKS handshake deadline passed"));
        }
        Ok(remaining)
    }
}

impl Read for DeadlineStream<'_> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let remaining = self.remaining()?;
        self.stream.set_read_timeout(Some(remaining))?;
        self.stream.read(buf)
    }
}

impl Write for DeadlineStream<'_> {
    fn write(&mut self, buf: &[u8]) -> io::Result<usize> {
        let remaining = self.remaining()?;
        self.stream.set_write_timeout(Some(remaining))?;
        self.stream.write(buf)
    }

    fn flush(&mut self) -> io::Result<()> {
        self.stream.flush()
    }
}

/// Connects to the bridge, sends the SOCKS reply, and relays until both sides
/// are done (see [`relay_streams`]).
///
/// # Cancel safety
///
/// cancel-safe: the future owns the app and bridge streams; dropping it
/// closes both, and no state outlives it.
async fn connect_and_relay_async(stream: TcpStream, bridge: &WebTunnelBridgeConfig) -> io::Result<()> {
    use tokio::io::AsyncWriteExt;

    stream.set_nonblocking(true)?;
    let mut client = tokio::net::TcpStream::from_std(stream)?;
    let connected = tokio::time::timeout(BRIDGE_CONNECT_TIMEOUT, connect_webtunnel_async(bridge)).await;
    let webtunnel = match connected {
        Ok(Ok(webtunnel)) => webtunnel,
        Ok(Err(error)) => {
            let _ = client.write_all(&socks_reply(SOCKS_GENERAL_FAILURE)).await;
            return Err(io::Error::other(error.to_string()));
        }
        Err(_elapsed) => {
            let _ = client.write_all(&socks_reply(SOCKS_GENERAL_FAILURE)).await;
            return Err(io::Error::new(io::ErrorKind::TimedOut, "WebTunnel bridge connect timed out"));
        }
    };
    client.write_all(&socks_reply(0x00)).await?;
    relay_streams(client, webtunnel, HALF_CLOSE_DRAIN_TIMEOUT).await
}

/// Copies both directions until both end. Each direction moves data as soon
/// as it arrives, and EOF on one side shuts down the write half of the other.
/// Once one direction has ended, the other ends if it moves no byte for
/// `drain`; a busy one-way transfer after a half-close keeps going.
///
/// # Cancel safety
///
/// cancel-safe: the future owns both streams; dropping it closes them.
async fn relay_streams<A, B>(client: A, bridge: B, drain: Duration) -> io::Result<()>
where
    A: AsyncRead + AsyncWrite + Unpin + Send,
    B: AsyncRead + AsyncWrite + Unpin + Send,
{
    let (mut client_read, mut client_write) = tokio::io::split(client);
    let (mut bridge_read, mut bridge_write) = tokio::io::split(bridge);
    let progress = AtomicU64::new(0);
    let upload = copy_then_shutdown(&mut client_read, &mut bridge_write, &progress);
    let download = copy_then_shutdown(&mut bridge_read, &mut client_write, &progress);
    tokio::pin!(upload, download);
    let mut rest: Pin<&mut (dyn Future<Output = io::Result<()>> + Send)> = tokio::select! {
        ended = &mut upload => { ended?; download }
        ended = &mut download => { ended?; upload }
    };
    loop {
        // Ordering: the counter is a progress hint read by this task only.
        let before = progress.load(Ordering::Relaxed);
        match tokio::time::timeout(drain, &mut rest).await {
            Ok(result) => return result,
            Err(_elapsed) if progress.load(Ordering::Relaxed) == before => {
                return Err(io::Error::new(io::ErrorKind::TimedOut, "WebTunnel half-closed relay went idle"));
            }
            Err(_elapsed) => {}
        }
    }
}

/// Copies `reader` to `writer`, counts each chunk in `progress`, then shuts
/// down `writer`.
///
/// # Cancel safety
///
/// NOT cancel-safe: a chunk read but not yet written is lost on drop; the
/// relay drops it only to close the whole flow.
async fn copy_then_shutdown<R, W>(reader: &mut R, writer: &mut W, progress: &AtomicU64) -> io::Result<()>
where
    R: AsyncRead + Unpin + Send,
    W: AsyncWrite + Unpin + Send,
{
    use tokio::io::{AsyncReadExt, AsyncWriteExt};

    let mut buffer = vec![0_u8; 16 * 1024];
    loop {
        let read = reader.read(&mut buffer).await?;
        if read == 0 {
            break;
        }
        writer.write_all(&buffer[..read]).await?;
        // Ordering: see `relay_streams`.
        progress.fetch_add(1, Ordering::Relaxed);
    }
    writer.shutdown().await
}

fn read_socks5_request<S: Read + Write>(stream: &mut S) -> io::Result<SocksConnectRequest> {
    let version = read_u8(stream)?;
    if version != SOCKS_VERSION {
        return Err(invalid_data(format!("unsupported SOCKS version {version:#x}")));
    }
    let method_count = read_u8(stream)? as usize;
    let mut methods = vec![0_u8; method_count];
    stream.read_exact(&mut methods)?;
    let auth_method = selected_auth_method(&methods);
    stream.write_all(&[SOCKS_VERSION, auth_method])?;
    stream.flush()?;
    if auth_method == SOCKS_NO_ACCEPTABLE_METHODS {
        return Err(invalid_data("client offered no supported SOCKS5 auth method"));
    }

    let bridge = if auth_method == SOCKS_USERNAME_PASSWORD { Some(read_rfc1929_auth(stream)?) } else { None };
    let request_version = read_u8(stream)?;
    if request_version != SOCKS_VERSION {
        return Err(invalid_data(format!("unsupported SOCKS request version {request_version:#x}")));
    }
    let command = read_u8(stream)?;
    let reserved = read_u8(stream)?;
    if command != SOCKS_CONNECT || reserved != 0 {
        return Err(invalid_data("only SOCKS5 CONNECT is supported"));
    }
    let target_host = read_socks_host(stream)?;
    let target_port = read_u16(stream)?;
    Ok(SocksConnectRequest { target_host, target_port, bridge })
}

fn selected_auth_method(methods: &[u8]) -> u8 {
    if methods.contains(&SOCKS_USERNAME_PASSWORD) {
        SOCKS_USERNAME_PASSWORD
    } else if methods.contains(&SOCKS_NO_AUTH) {
        SOCKS_NO_AUTH
    } else {
        SOCKS_NO_ACCEPTABLE_METHODS
    }
}

fn read_rfc1929_auth<S: Read + Write>(stream: &mut S) -> io::Result<WebTunnelBridgeConfig> {
    let version = read_u8(stream)?;
    if version != RFC1929_VERSION {
        return Err(invalid_data(format!("unsupported RFC1929 version {version:#x}")));
    }
    let username_len = read_u8(stream)? as usize;
    let mut username = vec![0_u8; username_len];
    stream.read_exact(&mut username)?;
    let password_len = read_u8(stream)? as usize;
    let mut password = vec![0_u8; password_len];
    stream.read_exact(&mut password)?;
    let args = decode_pt_auth_args(&username, &password).map_err(invalid_data)?;
    let bridge = parse_client_pt_args(&args).map_err(invalid_data)?;
    stream.write_all(&[RFC1929_VERSION, 0x00])?;
    stream.flush()?;
    Ok(bridge)
}

fn read_socks_host<S: Read>(stream: &mut S) -> io::Result<String> {
    match read_u8(stream)? {
        SOCKS_ATYP_IPV4 => {
            let mut bytes = [0_u8; 4];
            stream.read_exact(&mut bytes)?;
            Ok(format!("{}.{}.{}.{}", bytes[0], bytes[1], bytes[2], bytes[3]))
        }
        SOCKS_ATYP_DOMAIN => {
            let len = read_u8(stream)? as usize;
            let mut bytes = vec![0_u8; len];
            stream.read_exact(&mut bytes)?;
            String::from_utf8(bytes).map_err(invalid_data)
        }
        SOCKS_ATYP_IPV6 => {
            let mut bytes = [0_u8; 16];
            stream.read_exact(&mut bytes)?;
            Ok(std::net::Ipv6Addr::from(bytes).to_string())
        }
        atyp => Err(invalid_data(format!("unsupported SOCKS address type {atyp:#x}"))),
    }
}

fn write_socks_reply<S: Write>(stream: &mut S, reply: u8) -> io::Result<()> {
    stream.write_all(&socks_reply(reply))?;
    stream.flush()
}

fn socks_reply(reply: u8) -> [u8; 10] {
    [SOCKS_VERSION, reply, 0x00, SOCKS_ATYP_IPV4, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00]
}

fn read_u8<S: Read>(stream: &mut S) -> io::Result<u8> {
    let mut byte = [0_u8; 1];
    stream.read_exact(&mut byte)?;
    Ok(byte[0])
}

fn read_u16<S: Read>(stream: &mut S) -> io::Result<u16> {
    let mut bytes = [0_u8; 2];
    stream.read_exact(&mut bytes)?;
    Ok(u16::from_be_bytes(bytes))
}

fn invalid_data(error: impl fmt::Display) -> io::Error {
    io::Error::new(io::ErrorKind::InvalidData, error.to_string())
}

#[cfg(test)]
mod tests {
    use std::io::{Read, Write};
    use std::net::{Shutdown, TcpListener, TcpStream};
    use std::thread;
    use std::time::{Duration, Instant};

    use boring::asn1::Asn1Time;
    use boring::bn::BigNum;
    use boring::ec::{EcGroup, EcKey};
    use boring::hash::MessageDigest;
    use boring::nid::Nid;
    use boring::pkey::{PKey, Private};
    use boring::ssl::{SslAcceptor, SslMethod};
    use boring::x509::extension::SubjectAlternativeName;
    use boring::x509::{X509, X509NameBuilder};
    use local_network_fixture::WebTunnelFixture;

    use super::{connect_and_relay_async, pt_runtime, relay_streams};
    use crate::bridge_line::{WebTunnelBridgeConfig, parse_bridge_line};

    const SOCKS_REPLY_LEN: usize = 10;

    fn bridge_for(addr: std::net::SocketAddr, url: &str, root_pem: &str) -> WebTunnelBridgeConfig {
        let mut bridge = parse_bridge_line(&format!(
            "Bridge webtunnel 192.0.2.3:1 url={url} addr={addr} servername=localhost utls=hellochrome_auto"
        ))
        .expect("bridge line");
        bridge.root_certificate_pem = Some(root_pem.to_owned());
        bridge
    }

    /// Runs `connect_and_relay` for one accepted app connection and returns
    /// the app side after the SOCKS success reply.
    fn relay_client(bridge: WebTunnelBridgeConfig) -> TcpStream {
        let listener = TcpListener::bind("127.0.0.1:0").expect("bind relay listener");
        let addr = listener.local_addr().expect("relay addr");
        thread::spawn(move || {
            let (stream, _) = listener.accept().expect("accept app connection");
            let runtime = pt_runtime().expect("PT runtime");
            let _ = runtime.block_on(connect_and_relay_async(stream, &bridge));
        });
        let mut client = TcpStream::connect(addr).expect("connect relay");
        client.set_read_timeout(Some(Duration::from_secs(5))).expect("client read timeout");
        let mut reply = [0_u8; SOCKS_REPLY_LEN];
        client.read_exact(&mut reply).expect("read SOCKS reply");
        assert_eq!(reply[1], 0x00, "SOCKS CONNECT must succeed");
        client
    }

    fn self_signed_localhost() -> (X509, PKey<Private>) {
        let group = EcGroup::from_curve_name(Nid::X9_62_PRIME256V1).expect("ec group");
        let key = PKey::from_ec_key(EcKey::generate(&group).expect("ec key")).expect("pkey");
        let mut name = X509NameBuilder::new().expect("name builder");
        name.append_entry_by_nid(Nid::COMMONNAME, "localhost").expect("common name");
        let name = name.build();
        let mut builder = X509::builder().expect("x509 builder");
        builder.set_version(2).expect("version");
        builder
            .set_serial_number(&BigNum::from_u32(1).expect("bn").to_asn1_integer().expect("serial"))
            .expect("serial");
        builder.set_subject_name(&name).expect("subject");
        builder.set_issuer_name(&name).expect("issuer");
        builder.set_pubkey(&key).expect("pubkey");
        builder.set_not_before(&Asn1Time::days_from_now(0).expect("not before")).expect("not before");
        builder.set_not_after(&Asn1Time::days_from_now(1).expect("not after")).expect("not after");
        let san =
            SubjectAlternativeName::new().dns("localhost").build(&builder.x509v3_context(None, None)).expect("san");
        builder.append_extension(&san).expect("append san");
        builder.sign(&key, MessageDigest::sha256()).expect("sign");
        (builder.build(), key)
    }

    /// A bridge that accepts the upgrade, pushes `bytes` downstream, then
    /// closes. The app never writes after its request, as in a download.
    fn start_push_bridge(bytes: usize) -> WebTunnelBridgeConfig {
        let (cert, key) = self_signed_localhost();
        let root_pem = String::from_utf8(cert.to_pem().expect("cert pem")).expect("pem utf8");
        let mut acceptor = SslAcceptor::mozilla_intermediate(SslMethod::tls()).expect("acceptor");
        acceptor.set_certificate(&cert).expect("cert");
        acceptor.set_private_key(&key).expect("key");
        let acceptor = acceptor.build();
        let listener = TcpListener::bind("127.0.0.1:0").expect("bind bridge");
        let addr = listener.local_addr().expect("bridge addr");
        thread::spawn(move || {
            let (stream, _) = listener.accept().expect("accept relay");
            let mut tls = acceptor.accept(stream).expect("bridge TLS accept");
            let mut head = Vec::new();
            let mut byte = [0_u8; 1];
            while !head.ends_with(b"\r\n\r\n") {
                tls.read_exact(&mut byte).expect("read upgrade request");
                head.push(byte[0]);
            }
            tls.write_all(b"HTTP/1.1 101 Switching Protocols\r\nConnection: upgrade\r\nUpgrade: websocket\r\n\r\n")
                .expect("write 101");
            let chunk = [0x5a_u8; 16 * 1024];
            let mut left = bytes;
            while left > 0 {
                let len = left.min(chunk.len());
                tls.write_all(&chunk[..len]).expect("push payload");
                left -= len;
            }
            let _ = tls.shutdown();
        });
        bridge_for(addr, &format!("https://localhost:{}/secret", addr.port()), &root_pem)
    }

    #[test]
    fn download_is_not_throttled_by_the_idle_upload_direction() {
        const TOTAL: usize = 4 * 1024 * 1024;
        let mut client = relay_client(start_push_bridge(TOTAL));

        let started = Instant::now();
        let mut received = 0;
        let mut buffer = [0_u8; 64 * 1024];
        while received < TOTAL {
            match client.read(&mut buffer) {
                Ok(0) => break,
                Ok(read) => received += read,
                Err(error) => panic!("download stalled after {received} bytes: {error}"),
            }
            assert!(started.elapsed() < Duration::from_secs(5), "download too slow: {received} bytes");
        }

        assert_eq!(received, TOTAL);
    }

    #[test]
    fn app_eof_reaches_the_bridge_and_bridge_eof_reaches_the_app() {
        let fixture = WebTunnelFixture::start("/secret").expect("start WebTunnel fixture");
        let mut client = relay_client(bridge_for(fixture.addr(), &fixture.url(), fixture.root_certificate_pem()));

        client.write_all(b"ping").expect("write tunnel payload");
        client.shutdown(Shutdown::Write).expect("half-close app side");

        // The echo bridge closes only after it sees EOF, so the app reads
        // the echo and then EOF only if the relay propagated both.
        let mut echoed = Vec::new();
        client.read_to_end(&mut echoed).expect("read echo and EOF");
        assert_eq!(echoed, b"ping");
    }

    /// A flow whose app side closed must not live forever because the bridge
    /// never closes its side.
    #[test]
    fn half_closed_relay_ends_within_the_drain_deadline() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};

        let runtime = pt_runtime().expect("PT runtime");
        runtime.block_on(async {
            let (relay_app_side, mut app) = tokio::io::duplex(1024);
            let (relay_bridge_side, mut bridge) = tokio::io::duplex(1024);
            let relay = tokio::spawn(relay_streams(relay_app_side, relay_bridge_side, Duration::from_millis(200)));

            app.shutdown().await.expect("app EOF");
            let mut byte = [0_u8; 1];
            assert_eq!(bridge.read(&mut byte).await.expect("bridge sees EOF"), 0);

            // The bridge stays open and silent.
            let ended = tokio::time::timeout(Duration::from_secs(3), relay).await;
            assert!(ended.is_ok(), "a half-closed relay must end after the drain deadline");
            drop(bridge);
        });
    }

    /// After a half-close the remaining direction may keep moving data for
    /// longer than the drain window: the window is an idle bound, not a fixed
    /// deadline from the first EOF.
    #[test]
    fn half_closed_relay_keeps_a_busy_direction_past_the_drain_window() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};

        let runtime = pt_runtime().expect("PT runtime");
        runtime.block_on(async {
            let (relay_app_side, mut app) = tokio::io::duplex(1024);
            let (relay_bridge_side, mut bridge) = tokio::io::duplex(1024);
            let relay = tokio::spawn(relay_streams(relay_app_side, relay_bridge_side, Duration::from_millis(300)));

            app.shutdown().await.expect("app EOF");
            let mut byte = [0_u8; 1];
            assert_eq!(bridge.read(&mut byte).await.expect("bridge sees EOF"), 0);

            // A one-way download that lasts 1.2 s, one byte every 100 ms.
            for index in 0..12_u8 {
                tokio::time::sleep(Duration::from_millis(100)).await;
                bridge.write_all(&[index]).await.expect("bridge writes during the drain");
            }
            let mut received = Vec::new();
            let mut buffer = [0_u8; 64];
            while received.len() < 12 {
                let read = tokio::time::timeout(Duration::from_secs(1), app.read(&mut buffer))
                    .await
                    .expect("download bytes keep arriving")
                    .expect("read download");
                assert_ne!(read, 0, "relay cut a busy direction after {} bytes", received.len());
                received.extend_from_slice(&buffer[..read]);
            }
            assert_eq!(received, (0..12_u8).collect::<Vec<_>>());

            // Once the bridge goes silent, the idle bound still ends the relay.
            let ended = tokio::time::timeout(Duration::from_secs(3), relay).await;
            assert!(ended.is_ok(), "an idle half-closed relay must end");
            drop(bridge);
        });
    }
}
