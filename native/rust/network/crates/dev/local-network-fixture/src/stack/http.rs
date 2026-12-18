use std::io::{self, ErrorKind, Read, Write};
use std::net::{Shutdown, SocketAddr, TcpListener};
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::thread::{self, JoinHandle};

use rustls::{ServerConfig, ServerConnection, StreamOwned};

use crate::event::{EventLog, event};
pub(crate) use crate::stack::http_types::{HttpRequest, HttpResponse};
use crate::types::IO_POLL_DELAY;

pub(crate) fn start_http_server<F>(
    bind_host: String,
    port: u16,
    stop: Arc<AtomicBool>,
    events: EventLog,
    tls: Option<Arc<ServerConfig>>,
    handler: F,
) -> io::Result<(JoinHandle<()>, u16)>
where
    F: Fn(HttpRequest, SocketAddr, Option<SocketAddr>) -> HttpResponse + Send + Sync + 'static,
{
    let listener = TcpListener::bind((bind_host.as_str(), port))?;
    listener.set_nonblocking(true)?;
    let local_port = listener.local_addr()?.port();
    let handler = Arc::new(handler);
    Ok((
        thread::spawn(move || {
            while !stop.load(Ordering::Relaxed) {
                match listener.accept() {
                    Ok((mut stream, peer)) => {
                        let handler = handler.clone();
                        let events = events.clone();
                        let tls = tls.clone();
                        thread::spawn(move || {
                            let _ = stream.set_nonblocking(false);
                            let local = stream.local_addr().ok();
                            let Some(config) = tls else {
                                serve_http_request(&mut stream, peer, local, &events, &*handler);
                                let _ = stream.shutdown(Shutdown::Both);
                                return;
                            };
                            let Ok(connection) = ServerConnection::new(config) else {
                                return;
                            };
                            let mut stream = StreamOwned::new(connection, stream);
                            serve_http_request(&mut stream, peer, local, &events, &*handler);
                            stream.conn.send_close_notify();
                            let _ = stream.flush();
                            let _ = stream.sock.shutdown(Shutdown::Both);
                        });
                    }
                    Err(err) if err.kind() == ErrorKind::WouldBlock => thread::sleep(IO_POLL_DELAY),
                    Err(_) => break,
                }
            }
        }),
        local_port,
    ))
}

fn serve_http_request<F>(
    stream: &mut (impl Read + Write),
    peer: SocketAddr,
    local: Option<SocketAddr>,
    events: &EventLog,
    handler: &F,
) where
    F: Fn(HttpRequest, SocketAddr, Option<SocketAddr>) -> HttpResponse,
{
    let response = match parse_http_request(stream) {
        Ok(request) => handler(request, peer, local),
        Err(err) => {
            events.record(event("http_error", "http", peer, local, &err.to_string(), 0, None));
            HttpResponse::not_found()
        }
    };
    let _ = stream.write_all(&response.to_bytes());
    let _ = stream.flush();
}

fn parse_http_request(stream: &mut impl Read) -> io::Result<HttpRequest> {
    let mut raw = read_until_marker(stream, b"\r\n\r\n");
    let request = String::from_utf8_lossy(&raw).into_owned();
    let first_line = request.lines().next().ok_or_else(|| io::Error::new(ErrorKind::InvalidData, "empty request"))?;
    let mut parts = first_line.split_whitespace();
    let method = parts.next().unwrap_or("GET").to_string();
    let target = parts.next().unwrap_or("/");
    let (path, query) = normalize_http_target(target);
    let content_length = request
        .lines()
        .find_map(|line| {
            let (name, value) = line.split_once(':')?;
            name.eq_ignore_ascii_case("content-length").then(|| value.trim().parse::<usize>().ok()).flatten()
        })
        .unwrap_or(0);
    let mut body = vec![0u8; content_length];
    if content_length > 0 {
        stream.read_exact(&mut body)?;
        raw.extend_from_slice(&body);
    }
    Ok(HttpRequest { method, path: path.to_string(), query: query.to_string(), body, raw })
}

fn normalize_http_target(target: &str) -> (&str, &str) {
    let normalized = if let Some((_, rest)) = target.split_once("://") {
        let slash = rest.find('/').map_or(rest.len(), |offset| offset + 1);
        let suffix = &rest[slash..];
        if suffix.is_empty() { "/" } else { suffix }
    } else {
        target
    };
    normalized.split_once('?').unwrap_or((normalized, ""))
}

pub(crate) fn read_until_marker(stream: &mut impl Read, marker: &[u8]) -> Vec<u8> {
    let mut buf = Vec::new();
    let mut chunk = [0u8; 1];
    while !buf.windows(marker.len()).any(|window| window == marker) {
        match stream.read(&mut chunk) {
            Ok(0) => break,
            Ok(read) => buf.extend_from_slice(&chunk[..read]),
            Err(_) => break,
        }
    }
    buf
}
