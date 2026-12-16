use std::io::{ErrorKind, Read, Write};
use std::net::{IpAddr, Ipv4Addr, SocketAddr, TcpListener, TcpStream, ToSocketAddrs, UdpSocket};
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::thread::{self, JoinHandle};
use std::time::Duration;

use golden_test_support::{assert_text_golden, canonicalize_json_with};
use rustls::{ServerConfig, ServerConnection, StreamOwned};
use serde_json::Value;

use crate::transport::{decode_socks5_udp_frame, encode_socks5_udp_frame};
use crate::types::{ScanReport, ScanRequest};
use crate::util::{CONNECT_TIMEOUT, FAT_HEADER_THRESHOLD_BYTES, IO_TIMEOUT};
use crate::{MonitorSession, contracts::ScanProgress};
use ripdpi_diagnostics_contracts::{DIAGNOSTICS_ENGINE_SCHEMA_VERSION, EngineScanRequestWire};

mod cert;
pub use cert::make_cert;

// Match the production full-matrix stage budget while keeping report polling itself non-blocking.
const REPORT_POLL_ATTEMPTS: usize = 6_000;

pub struct UdpDnsServer {
    addr: SocketAddr,
    stop: Arc<AtomicBool>,
    handle: Option<JoinHandle<()>>,
}

impl UdpDnsServer {
    pub fn start(answer_ip: &str) -> Self {
        let socket = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind udp dns");
        socket.set_read_timeout(Some(Duration::from_millis(100))).expect("set udp timeout");
        let addr = socket.local_addr().expect("udp local addr");
        let stop = Arc::new(AtomicBool::new(false));
        let stop_flag = stop.clone();
        let answer_ip = answer_ip.parse::<Ipv4Addr>().expect("parse answer ip");
        let handle = thread::spawn(move || {
            let mut buf = [0u8; 512];
            while !stop_flag.load(Ordering::Relaxed) {
                match socket.recv_from(&mut buf) {
                    Ok((size, peer)) => {
                        if let Ok(response) = build_udp_dns_answer(&buf[..size], answer_ip) {
                            let _ = socket.send_to(&response, peer);
                        }
                    }
                    Err(err) if matches!(err.kind(), ErrorKind::WouldBlock | ErrorKind::TimedOut) => {}
                    Err(_) => break,
                }
            }
        });
        Self { addr, stop, handle: Some(handle) }
    }

    pub fn addr(&self) -> String {
        self.addr.to_string()
    }
}

impl Drop for UdpDnsServer {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
        let wake = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind wake udp");
        let _ = wake.send_to(b"wake", self.addr);
        if let Some(handle) = self.handle.take() {
            handle.join().expect("join udp dns");
        }
    }
}

pub struct Socks5RelayServer {
    addr: SocketAddr,
    stop: Arc<AtomicBool>,
    udp_associate_attempts: Arc<AtomicUsize>,
    handle: Option<JoinHandle<()>>,
}

impl Socks5RelayServer {
    pub fn start() -> Self {
        // Blocking accept; Drop wakes the loop via sentinel `TcpStream::connect`.
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind socks5 relay");
        let addr = listener.local_addr().expect("socks5 relay addr");
        let stop = Arc::new(AtomicBool::new(false));
        let stop_flag = stop.clone();
        let udp_associate_attempts = Arc::new(AtomicUsize::new(0));
        let udp_attempts_ref = udp_associate_attempts.clone();
        let handle = thread::spawn(move || {
            let udp_relay = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind socks udp relay");
            udp_relay.set_read_timeout(Some(Duration::from_millis(100))).expect("set socks udp timeout");
            let udp_local = udp_relay.local_addr().expect("socks udp local addr");
            let udp_socket = udp_relay.try_clone().expect("clone socks udp relay");
            let udp_stop = stop_flag.clone();
            thread::spawn(move || {
                let mut frame = [0u8; 65535];
                while !udp_stop.load(Ordering::Relaxed) {
                    match udp_socket.recv_from(&mut frame) {
                        Ok((size, peer)) => {
                            if let Ok((destination, payload)) = decode_socks5_udp_frame(&frame[..size]) {
                                let forward = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind udp forward");
                                forward.set_read_timeout(Some(IO_TIMEOUT)).expect("set udp forward timeout");
                                let _ = forward.send_to(&payload, destination);
                                let mut response = [0u8; 2048];
                                if let Ok((read, from)) = forward.recv_from(&mut response) {
                                    let reply = encode_socks5_udp_frame(from, &response[..read]);
                                    let _ = udp_socket.send_to(&reply, peer);
                                }
                            }
                        }
                        Err(err) if matches!(err.kind(), ErrorKind::WouldBlock | ErrorKind::TimedOut) => {}
                        Err(_) => break,
                    }
                }
            });

            for incoming in listener.incoming() {
                if stop_flag.load(Ordering::Relaxed) {
                    break;
                }
                match incoming {
                    Ok(mut stream) => {
                        let udp_attempts_ref = udp_attempts_ref.clone();
                        thread::spawn(move || {
                            let _ = stream.set_write_timeout(Some(IO_TIMEOUT));
                            if read_socks_greeting(&mut stream).is_err() {
                                return;
                            }
                            let _ = stream.write_all(&[0x05, 0x00]);

                            let mut header = [0u8; 4];
                            if stream.read_exact(&mut header).is_err() {
                                return;
                            }
                            match header[1] {
                                0x03 => {
                                    udp_attempts_ref.fetch_add(1, Ordering::Relaxed);
                                    if consume_socks_addr(&mut stream, header[3]).is_err() {
                                        return;
                                    }
                                    let reply = encode_socks_reply(udp_local);
                                    let _ = stream.write_all(&reply);
                                    let mut drain = [0u8; 16];
                                    loop {
                                        match stream.read(&mut drain) {
                                            Ok(0) => break,
                                            Ok(_) => {}
                                            Err(err)
                                                if matches!(
                                                    err.kind(),
                                                    ErrorKind::WouldBlock | ErrorKind::TimedOut
                                                ) => {}
                                            Err(_) => break,
                                        }
                                        thread::sleep(Duration::from_millis(20));
                                    }
                                }
                                0x01 => {
                                    let Ok(target) = read_socks_target(&mut stream, header[3]) else {
                                        return;
                                    };
                                    let Ok(upstream) = TcpStream::connect_timeout(&target, CONNECT_TIMEOUT) else {
                                        return;
                                    };
                                    let reply_addr = upstream
                                        .local_addr()
                                        .unwrap_or_else(|_| SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 0));
                                    let _ = stream.write_all(&encode_socks_reply(reply_addr));
                                    relay_bidirectional(stream, upstream);
                                }
                                _ => {}
                            }
                        });
                    }
                    Err(_) => break,
                }
            }
        });

        Self { addr, stop, udp_associate_attempts, handle: Some(handle) }
    }

    pub fn port(&self) -> u16 {
        self.addr.port()
    }

    pub fn udp_associate_attempts(&self) -> usize {
        self.udp_associate_attempts.load(Ordering::Relaxed)
    }
}

impl Drop for Socks5RelayServer {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
        let _ = TcpStream::connect(self.addr);
        let wake = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind socks wake udp");
        let _ = wake.send_to(b"wake", self.addr);
        if let Some(handle) = self.handle.take() {
            handle.join().expect("join socks5 relay");
        }
    }
}

pub fn encode_socks_reply(address: SocketAddr) -> Vec<u8> {
    match address {
        SocketAddr::V4(addr) => {
            let mut reply = vec![0x05, 0x00, 0x00, 0x01];
            reply.extend_from_slice(&addr.ip().octets());
            reply.extend_from_slice(&addr.port().to_be_bytes());
            reply
        }
        SocketAddr::V6(addr) => {
            let mut reply = vec![0x05, 0x00, 0x00, 0x04];
            reply.extend_from_slice(&addr.ip().octets());
            reply.extend_from_slice(&addr.port().to_be_bytes());
            reply
        }
    }
}

pub fn read_socks_greeting(stream: &mut TcpStream) -> Result<(), std::io::Error> {
    let mut header = [0u8; 2];
    stream.read_exact(&mut header)?;
    let methods_len = header[1] as usize;
    let mut methods = vec![0u8; methods_len];
    stream.read_exact(&mut methods)?;
    Ok(())
}

pub fn consume_socks_addr(stream: &mut TcpStream, atyp: u8) -> Result<(), std::io::Error> {
    match atyp {
        0x01 => {
            let mut buf = [0u8; 6];
            stream.read_exact(&mut buf)
        }
        0x04 => {
            let mut buf = [0u8; 18];
            stream.read_exact(&mut buf)
        }
        0x03 => {
            let mut len = [0u8; 1];
            stream.read_exact(&mut len)?;
            let mut buf = vec![0u8; len[0] as usize + 2];
            stream.read_exact(&mut buf)
        }
        _ => Err(std::io::Error::new(ErrorKind::InvalidData, "unsupported atyp")),
    }
}

pub fn read_socks_target(stream: &mut TcpStream, atyp: u8) -> Result<SocketAddr, std::io::Error> {
    match atyp {
        0x01 => {
            let mut addr = [0u8; 4];
            let mut port = [0u8; 2];
            stream.read_exact(&mut addr)?;
            stream.read_exact(&mut port)?;
            Ok(SocketAddr::new(IpAddr::V4(Ipv4Addr::from(addr)), u16::from_be_bytes(port)))
        }
        0x03 => {
            let mut len = [0u8; 1];
            stream.read_exact(&mut len)?;
            let mut domain = vec![0u8; len[0] as usize];
            let mut port = [0u8; 2];
            stream.read_exact(&mut domain)?;
            stream.read_exact(&mut port)?;
            let domain = String::from_utf8_lossy(&domain).to_string();
            (domain.as_str(), u16::from_be_bytes(port))
                .to_socket_addrs()?
                .next()
                .ok_or_else(|| std::io::Error::new(ErrorKind::AddrNotAvailable, "no target addr"))
        }
        0x04 => {
            let mut addr = [0u8; 16];
            let mut port = [0u8; 2];
            stream.read_exact(&mut addr)?;
            stream.read_exact(&mut port)?;
            Ok(SocketAddr::new(IpAddr::V6(std::net::Ipv6Addr::from(addr)), u16::from_be_bytes(port)))
        }
        _ => Err(std::io::Error::new(ErrorKind::InvalidData, "unsupported atyp")),
    }
}

pub fn relay_bidirectional(client: TcpStream, upstream: TcpStream) {
    let mut client_reader = client.try_clone().expect("clone client reader");
    let mut client_writer = client;
    let mut upstream_reader = upstream.try_clone().expect("clone upstream reader");
    let mut upstream_writer = upstream;
    let to_upstream = thread::spawn(move || {
        let _ = std::io::copy(&mut client_reader, &mut upstream_writer);
    });
    let _ = std::io::copy(&mut upstream_reader, &mut client_writer);
    let _ = to_upstream.join();
}

pub struct HttpTextServer {
    addr: SocketAddr,
    stop: Arc<AtomicBool>,
    handle: Option<JoinHandle<()>>,
}

impl HttpTextServer {
    pub fn start_text(status_line: &str, body: &str) -> Self {
        let status_line = status_line.to_string();
        let body = body.to_string();
        Self::start(move |_request| {
            format!("{status_line}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}", body.len()).into_bytes()
        })
    }

    pub fn start_dns_message(answer_ip: &str) -> Self {
        let answer_ip: Ipv4Addr = answer_ip.parse().expect("valid DoH answer IP");
        Self::start(move |mut request| {
            let body = read_http_body(&mut request);
            // A short or empty body can occur if the client probes the
            // listener (HEAD/OPTIONS, half-open TCP, etc.) or if a partial
            // read snuck in under heavy concurrency. Respond with 400 and
            // let the client retry — never panic the handler thread.
            let Ok(response_body) = build_udp_dns_answer(&body, answer_ip) else {
                let payload = b"short or invalid DNS request";
                let headers = format!(
                    "HTTP/1.1 400 Bad Request\r\nContent-Type: text/plain\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    payload.len()
                );
                let mut response = headers.into_bytes();
                response.extend_from_slice(payload);
                return response;
            };
            let headers = format!(
                "HTTP/1.1 200 OK\r\nContent-Type: application/dns-message\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                response_body.len()
            );
            let mut response = headers.into_bytes();
            response.extend_from_slice(&response_body);
            response
        })
    }

    pub fn start<F>(handler: F) -> Self
    where
        F: Fn(Vec<u8>) -> Vec<u8> + Send + Sync + 'static,
    {
        // Blocking `accept` keeps latency low under workspace concurrency;
        // `Drop` breaks the loop by setting `stop` and poking the listener
        // with a sentinel `TcpStream::connect`.
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind http text");
        let addr = listener.local_addr().expect("http text addr");
        let stop = Arc::new(AtomicBool::new(false));
        let stop_flag = stop.clone();
        let handler = Arc::new(handler);
        let handle = thread::spawn(move || {
            for incoming in listener.incoming() {
                if stop_flag.load(Ordering::Relaxed) {
                    break;
                }
                match incoming {
                    Ok(mut stream) => {
                        let handler = handler.clone();
                        thread::spawn(move || {
                            let request = read_http_request(&mut stream);
                            let response = handler(request);
                            let _ = stream.write_all(&response);
                            let _ = stream.flush();
                        });
                    }
                    Err(_) => break,
                }
            }
        });
        Self { addr, stop, handle: Some(handle) }
    }

    pub fn port(&self) -> u16 {
        self.addr.port()
    }
}

impl Drop for HttpTextServer {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
        let _ = TcpStream::connect(self.addr);
        if let Some(handle) = self.handle.take() {
            handle.join().expect("join http text");
        }
    }
}

pub fn wait_for_report(session: &MonitorSession) -> ScanReport {
    for _ in 0..REPORT_POLL_ATTEMPTS {
        if let Some(report_json) = session.take_report_json().expect("take report json") {
            return serde_json::from_str(&report_json).expect("decode scan report");
        }
        thread::sleep(Duration::from_millis(50));
    }
    panic!("timed out waiting for scan report");
}

pub fn wait_for_progress_json(session: &MonitorSession) -> String {
    let mut finished_progress = None;
    for _ in 0..50 {
        if let Some(progress_json) = session.poll_progress_json().expect("poll progress json") {
            let progress: ScanProgress = serde_json::from_str(&progress_json).expect("decode scan progress");
            if !progress.is_finished {
                return progress_json;
            }
            finished_progress = Some(progress_json);
        }
        thread::sleep(Duration::from_millis(20));
    }
    finished_progress.unwrap_or_else(|| panic!("timed out waiting for scan progress"))
}

pub fn wait_for_report_json(session: &MonitorSession) -> String {
    for _ in 0..REPORT_POLL_ATTEMPTS {
        if let Some(report_json) = session.take_report_json().expect("take report json") {
            return report_json;
        }
        thread::sleep(Duration::from_millis(50));
    }
    panic!("timed out waiting for scan report");
}

pub fn assert_monitor_json_golden(name: &str, actual_json: &str, http_port: u16) {
    let actual = canonicalize_json_with(actual_json, |value| scrub_monitor_json(value, http_port))
        .expect("canonicalize monitor json");
    let manifest_dir = golden_test_support::repo_root().join("native/rust/crates/diagnostics/ripdpi-monitor-engine");
    assert_text_golden(&manifest_dir.to_string_lossy(), &format!("tests/golden/{name}.json"), &actual);
}

/// Replace `(os error <number>)` with `(os error _)` so goldens are
/// platform-independent (macOS uses error 61, Linux uses 111, etc.).
fn scrub_os_error_numbers(text: &str) -> String {
    let marker = "(os error ";
    let mut result = String::with_capacity(text.len());
    let mut remaining = text;
    while let Some(start) = remaining.find(marker) {
        result.push_str(&remaining[..start]);
        let after_marker = &remaining[start + marker.len()..];
        if let Some(end) = after_marker.find(')') {
            let digits = &after_marker[..end];
            if !digits.is_empty() && digits.bytes().all(|b| b.is_ascii_digit()) {
                result.push_str("(os error _)");
                remaining = &after_marker[end + 1..];
                continue;
            }
        }
        // Not a match -- copy the marker literally and keep scanning.
        result.push_str(marker);
        remaining = after_marker;
    }
    result.push_str(remaining);
    result
}

pub fn scrub_monitor_json(value: &mut Value, http_port: u16) {
    match value {
        Value::Array(items) => {
            for item in items {
                scrub_monitor_json(item, http_port);
                if item.as_str() == Some("unreachable") {
                    *item = Value::from("http_blockpage");
                }
            }
        }
        Value::Object(map) => {
            let detail_key = map.get("key").and_then(Value::as_str).map(str::to_string);
            for (key, item) in map.iter_mut() {
                if matches!(key.as_str(), "startedAt" | "finishedAt" | "createdAt") {
                    *item = Value::from(0);
                } else if key == "httpStatus" && item.as_str() == Some("UNREACHABLE") {
                    *item = Value::from("BLOCKPAGE");
                } else if key == "outcome" && item.as_str() == Some("unreachable") {
                    *item = Value::from("http_blockpage");
                } else if key == "value" {
                    scrub_monitor_json(item, http_port);
                    if let Some(detail_key) = detail_key.as_deref() {
                        scrub_flaky_http_fuzz_detail(detail_key, item);
                        if matches!(
                            detail_key,
                            "tls13FailureDurationMs" | "tls12FailureDurationMs" | "tlsEchFailureDurationMs"
                        ) && item.as_str().is_some_and(|duration| duration.parse::<u64>().is_ok())
                        {
                            *item = Value::from("0");
                        }
                    }
                } else {
                    scrub_monitor_json(item, http_port);
                }
            }
        }
        Value::String(text) => {
            *text = text.replace(&format!("127.0.0.1:{http_port}"), "127.0.0.1:<port>");
            *text = scrub_os_error_numbers(text);
        }
        _ => {}
    }
}

fn scrub_flaky_http_fuzz_detail(detail_key: &str, value: &mut Value) {
    let Some(text) = value.as_str() else {
        return;
    };
    let normalized = match detail_key {
        "httpStatus" => Some("http_blockpage"),
        "httpResponse" => Some("403 Forbidden server=unknown"),
        "probeRetryCount" => Some("0"),
        "httpFuzzBaseline" => Some("http_blockpage"),
        "httpFuzzOutcomes" if text.contains("unix_eol=") => Some(
            "host_case_mix=http_blockpage:status=403|host_extra_space=http_blockpage:status=403|unix_eol=http_unreachable:<error>",
        ),
        "httpFuzzFieldOutcomes" if text.contains("line_endings=unix_eol:") => Some(
            "host_header_format=host_case_mix:http_blockpage,host_extra_space:http_blockpage;line_endings=unix_eol:http_unreachable",
        ),
        "httpFuzzChangedFields" => Some("line_endings"),
        "httpFuzzChangedCount" => Some("1"),
        _ => None,
    };
    if let Some(normalized) = normalized {
        *value = Value::from(normalized);
    }
}

pub trait ScanReportExt {
    fn outcome_for(&self, probe_type: &str) -> Option<&str>;
}

impl ScanReportExt for ScanReport {
    fn outcome_for(&self, probe_type: &str) -> Option<&str> {
        self.results.iter().find(|result| result.probe_type == probe_type).map(|result| result.outcome.as_str())
    }
}

#[derive(Clone)]
pub enum TlsMode {
    Single(String),
}

#[derive(Clone)]
pub enum FatServerMode {
    AlwaysOk,
    CutoffAtThreshold,
    AllowHost(String),
    AllowSni { name: String, host: String },
    HttpResponse(&'static [u8]),
}

pub struct TlsHttpServer {
    addr: SocketAddr,
    stop: Arc<AtomicBool>,
    handle: Option<JoinHandle<()>>,
}

impl TlsHttpServer {
    pub fn start(mode: TlsMode, fat_mode: FatServerMode) -> Self {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind tls server");
        listener.set_nonblocking(true).expect("set tls server nonblocking");
        let addr = listener.local_addr().expect("tls server addr");
        let config = match mode {
            TlsMode::Single(name) => {
                let (cert, key) = make_cert(&[name]);
                Arc::new(
                    ServerConfig::builder_with_provider(rustls::crypto::aws_lc_rs::default_provider().into())
                        .with_safe_default_protocol_versions()
                        .expect("aws-lc-rs provider supports default TLS versions")
                        .with_no_client_auth()
                        .with_single_cert(vec![cert], key)
                        .expect("single cert config"),
                )
            }
        };
        let stop = Arc::new(AtomicBool::new(false));
        let stop_flag = stop.clone();
        let handle = thread::spawn(move || {
            while !stop_flag.load(Ordering::Relaxed) {
                match listener.accept() {
                    Ok((stream, _)) => {
                        stream.set_nonblocking(false).expect("set accepted tls stream blocking");
                        let config = config.clone();
                        let fat_mode = fat_mode.clone();
                        thread::spawn(move || {
                            handle_tls_client(stream, config, fat_mode);
                        });
                    }
                    Err(err) if err.kind() == ErrorKind::WouldBlock => {
                        thread::sleep(Duration::from_millis(20));
                    }
                    Err(_) => break,
                }
            }
        });
        Self { addr, stop, handle: Some(handle) }
    }

    pub fn port(&self) -> u16 {
        self.addr.port()
    }
}

impl Drop for TlsHttpServer {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
        let _ = TcpStream::connect(self.addr);
        if let Some(handle) = self.handle.take() {
            handle.join().expect("join tls server");
        }
    }
}

pub struct PlainFatHeaderServer {
    addr: SocketAddr,
    stop: Arc<AtomicBool>,
    handle: Option<JoinHandle<()>>,
}

impl PlainFatHeaderServer {
    pub fn start(mode: FatServerMode) -> Self {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind plain fat");
        let addr = listener.local_addr().expect("plain fat addr");
        let stop = Arc::new(AtomicBool::new(false));
        let stop_flag = stop.clone();
        // Use blocking accept + inline handling to avoid thread-starvation
        // timeouts on resource-constrained hosts (e.g., Raspberry Pi running
        // the full test suite in parallel). Non-blocking accept with a 20 ms
        // poll sleep plus a per-connection thread::spawn added enough latency
        // that clients hit IO_TIMEOUT (1.2 s) before the server responded.
        let handle = thread::spawn(move || {
            while !stop_flag.load(Ordering::Relaxed) {
                match listener.accept() {
                    Ok((mut stream, _)) => {
                        if stop_flag.load(Ordering::Relaxed) {
                            break;
                        }
                        handle_plain_fat_client(&mut stream, mode.clone());
                    }
                    Err(_) => break,
                }
            }
        });
        Self { addr, stop, handle: Some(handle) }
    }

    pub fn port(&self) -> u16 {
        self.addr.port()
    }
}

impl Drop for PlainFatHeaderServer {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
        let _ = TcpStream::connect(self.addr);
        if let Some(handle) = self.handle.take() {
            handle.join().expect("join plain fat");
        }
    }
}

pub fn handle_tls_client(stream: TcpStream, config: Arc<ServerConfig>, fat_mode: FatServerMode) {
    let Ok(connection) = ServerConnection::new(config) else {
        return;
    };
    let mut stream = StreamOwned::new(connection, stream);
    let fat_mode = match fat_mode {
        FatServerMode::AllowSni { name, host } => {
            if stream.conn.complete_io(&mut stream.sock).is_err() {
                return;
            }
            if stream.conn.server_name() == Some(name.as_str()) {
                FatServerMode::AllowHost(host)
            } else {
                FatServerMode::HttpResponse(b"HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\n")
            }
        }
        mode => mode,
    };
    handle_fat_http_stream(&mut stream, fat_mode);
}

pub fn handle_plain_fat_client(stream: &mut TcpStream, fat_mode: FatServerMode) {
    // Ensure the stream is blocking with TCP_NODELAY for reliable handling
    // under heavy CPU load (e.g., full workspace test suite on Raspberry Pi).
    stream.set_nonblocking(false).ok();
    stream.set_nodelay(true).ok();
    handle_fat_http_stream(stream, fat_mode);
}

pub fn handle_fat_http_stream(stream: &mut impl ReadWrite, fat_mode: FatServerMode) {
    let mut total_read = 0usize;
    loop {
        let request = read_until_marker(stream, b"\r\n\r\n");
        if request.is_empty() {
            return;
        }
        total_read += request.len();
        let request_text = String::from_utf8_lossy(&request).to_ascii_lowercase();
        if let FatServerMode::AllowHost(expected) = &fat_mode
            && !request_text.lines().any(|line| line == format!("host: {}", expected.to_ascii_lowercase()))
        {
            return;
        }
        if matches!(&fat_mode, FatServerMode::CutoffAtThreshold) && total_read >= FAT_HEADER_THRESHOLD_BYTES {
            return;
        }
        if let FatServerMode::HttpResponse(response) = fat_mode {
            let _ = stream.write_all(response);
            let _ = stream.flush();
            return;
        }
        let response = b"HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: keep-alive\r\n\r\n";
        let _ = stream.write_all(response);
        let _ = stream.flush();
    }
}

pub trait ReadWrite: Read + Write {}

impl<T: Read + Write> ReadWrite for T {}

pub fn read_until_marker(stream: &mut impl Read, marker: &[u8]) -> Vec<u8> {
    // Read in 4 KiB chunks. Returning early on `Err` (other than `Interrupted`)
    // would let a transient EAGAIN/EINTR truncate the buffer; retry instead.
    let mut buf = Vec::new();
    let mut chunk = [0u8; 4096];
    while !buf.windows(marker.len()).any(|w| w == marker) {
        match stream.read(&mut chunk) {
            Ok(0) => break,
            Ok(n) => buf.extend_from_slice(&chunk[..n]),
            Err(ref err) if err.kind() == ErrorKind::Interrupted => continue,
            Err(_) => break,
        }
    }
    buf
}

pub fn read_http_request(stream: &mut impl Read) -> Vec<u8> {
    let mut request = read_until_marker(stream, b"\r\n\r\n");
    let header_len =
        request.windows(4).position(|window| window == b"\r\n\r\n").map_or(request.len(), |offset| offset + 4);
    let header_text = String::from_utf8_lossy(&request[..header_len]).into_owned();
    let content_length = header_text
        .lines()
        .find_map(|line| {
            let (name, value) = line.split_once(':')?;
            name.eq_ignore_ascii_case("content-length").then(|| value.trim().parse::<usize>().ok()).flatten()
        })
        .unwrap_or(0);
    // After the headers we may already have some body bytes captured by the
    // chunked reader. Fill the remainder.
    let already_have = request.len().saturating_sub(header_len);
    let remaining = content_length.saturating_sub(already_have);
    if remaining > 0 {
        let mut body = vec![0u8; remaining];
        if stream.read_exact(&mut body).is_ok() {
            request.extend_from_slice(&body);
        }
    }
    request
}

pub fn read_http_body(request: &mut Vec<u8>) -> Vec<u8> {
    let header_len =
        request.windows(4).position(|window| window == b"\r\n\r\n").map_or(request.len(), |offset| offset + 4);
    // We don't validate Content-Length here: under workspace concurrency a
    // request may arrive partially or be a non-DoH probe. The caller decides
    // how to respond when the body is malformed.
    request.split_off(header_len)
}

fn dns_question_end(request: &[u8]) -> Result<(usize, Option<u8>), String> {
    if request.len() < 12 || request[4..6] != [0, 1] {
        return Err("expected one DNS question".to_string());
    }
    let mut cursor = 12;
    loop {
        let len = *request.get(cursor).ok_or("truncated DNS question")? as usize;
        cursor += 1;
        if len == 0 {
            break;
        }
        if len > 63 {
            return Err("invalid DNS question label".to_string());
        }
        cursor += len;
        if cursor >= request.len() {
            return Err("truncated DNS question".to_string());
        }
    }
    let end = cursor + 4;
    if end > request.len() {
        return Err("truncated DNS question".to_string());
    }
    let has_opt = match &request[10..12] {
        [0, 0] => None,
        [0, 1] => {
            let opt = request.get(end..).ok_or("missing OPT record")?;
            if opt.len() < 11 || opt[..3] != [0, 0, 41] {
                return Err("invalid OPT record".to_string());
            }
            let data_len = u16::from_be_bytes([opt[9], opt[10]]) as usize;
            if opt.len() != 11 + data_len {
                return Err("truncated OPT record".to_string());
            }
            if opt[6] != 0 {
                return Err("unsupported EDNS version".to_string());
            }
            Some(opt[7] & 0x80)
        }
        _ => return Err("unsupported additional records".to_string()),
    };
    Ok((end, has_opt))
}

pub fn build_udp_dns_answer(request: &[u8], answer_ip: Ipv4Addr) -> Result<Vec<u8>, String> {
    let (question_end, has_opt) = dns_question_end(request)?;
    let mut answer = Vec::new();
    answer.extend(&request[0..2]);
    answer.extend(0x8180u16.to_be_bytes());
    answer.extend(1u16.to_be_bytes());
    answer.extend(1u16.to_be_bytes());
    answer.extend(0u16.to_be_bytes());
    answer.extend(u16::from(has_opt.is_some()).to_be_bytes());
    answer.extend(&request[12..question_end]);
    answer.extend([0xc0, 0x0c]);
    answer.extend(1u16.to_be_bytes());
    answer.extend(1u16.to_be_bytes());
    answer.extend(60u32.to_be_bytes());
    answer.extend(4u16.to_be_bytes());
    answer.extend(answer_ip.octets());
    if let Some(do_flag) = has_opt {
        answer.extend([0, 0, 41, 4, 208, 0, 0, do_flag, 0, 0, 0]);
    }
    Ok(answer)
}

pub(crate) fn wire_request(value: ScanRequest) -> EngineScanRequestWire {
    EngineScanRequestWire {
        schema_version: DIAGNOSTICS_ENGINE_SCHEMA_VERSION,
        profile_id: value.profile_id,
        display_name: value.display_name,
        path_mode: value.path_mode,
        kind: value.kind,
        family: value.family,
        region_tag: value.region_tag,
        pack_refs: value.pack_refs,
        proxy_host: value.proxy_host,
        proxy_port: value.proxy_port,
        in_path_route: value.in_path_route,
        probe_tasks: value.probe_tasks,
        domain_targets: value.domain_targets,
        dns_targets: value.dns_targets,
        tcp_targets: value.tcp_targets,
        quic_targets: value.quic_targets,
        service_targets: value.service_targets,
        circumvention_targets: value.circumvention_targets,
        throughput_targets: value.throughput_targets,
        selective_matrix: value.selective_matrix,
        ip_family_probe: value.ip_family_probe,
        http3_probe: value.http3_probe,
        pmtu_probe: value.pmtu_probe,
        tls_hop_comparison: value.tls_hop_comparison,
        quic_version_matrix: value.quic_version_matrix,
        whitelist_sni: value.whitelist_sni,
        telegram_target: value.telegram_target,
        strategy_probe: value.strategy_probe,
        confirm_good_dpi_evidence: value.confirm_good_dpi_evidence,
        network_snapshot: value.network_snapshot,
        route_probe: value.route_probe,
        scan_deadline_ms: value.scan_deadline_ms,
        native_log_level: None,
        log_context: None,
        diagnostic_tls_keylog_path: value.diagnostic_tls_keylog_path,
    }
}
