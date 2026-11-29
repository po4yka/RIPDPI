use std::io::{self, ErrorKind, Read, Write};
use std::time::{Duration, Instant};

use ripdpi_diagnostics_contracts::util::{active_scan_io_deadline, bounded_scan_io_timeout, with_scan_io_deadline};

use crate::http::{parse_http_response_head, read_http_headers_io};
use crate::transport::{ConnectionStream, ProbeStream, run_with_socket_abort_watchdog};
use crate::util::{MAX_HTTP_BYTES, parse_content_length};

use super::request_io::write_ordinary_head_request;
use super::status_types::StallEndMode;

pub const VOLUME_LEG_BYTES: usize = 20 * 1024;
const VOLUME_IDLE_TIMEOUT: Duration = Duration::from_secs(4);
const VOLUME_LEG_BUDGET: Duration = Duration::from_secs(20);
const PAD_LINES_PER_REQUEST: usize = 6;
const PAD_LINE_BYTES: usize = 1000;
const MAX_UPLOAD_REQUESTS: usize = 8;
const MAX_DOWNLOAD_REQUESTS: usize = 4;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum VolumeStatus {
    Verified,
    NotCovered,
    Refused,
    Stalled,
    NotRun,
}

impl VolumeStatus {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Verified => "verified",
            Self::NotCovered => "not_covered",
            Self::Refused => "refused",
            Self::Stalled => "stalled",
            Self::NotRun => "not_run",
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum StallDirection {
    Upload,
    Download,
}

impl StallDirection {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Upload => "upload",
            Self::Download => "download",
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct VolumeLegObservation {
    pub status: VolumeStatus,
    pub upload_bytes: usize,
    pub download_bytes: usize,
    pub stall_direction: Option<StallDirection>,
    pub stall_end_mode: Option<StallEndMode>,
    pub stall_bytes: usize,
    pub ordinary_exchange: Option<bool>,
    pub error: Option<String>,
}

impl VolumeLegObservation {
    pub fn not_run(reason: impl Into<String>) -> Self {
        Self {
            status: VolumeStatus::NotRun,
            upload_bytes: 0,
            download_bytes: 0,
            stall_direction: None,
            stall_end_mode: None,
            stall_bytes: 0,
            ordinary_exchange: None,
            error: Some(reason.into()),
        }
    }

    pub fn ordinary_exchange_label(&self) -> &'static str {
        match self.ordinary_exchange {
            Some(true) => "ok",
            Some(false) => "failed",
            None => "not_run",
        }
    }
}

pub fn run_volume_leg(
    open: &mut dyn FnMut() -> Result<ConnectionStream, String>,
    host_header: &str,
    path: &str,
    should_abort: &(dyn Fn() -> bool + Sync),
) -> VolumeLegObservation {
    let budget = Instant::now() + VOLUME_LEG_BUDGET;
    let deadline = active_scan_io_deadline().map_or(budget, |deadline| deadline.min(budget));
    let mut observation =
        with_scan_io_deadline(Some(deadline), || run_bounded_leg(open, host_header, path, should_abort));
    if observation.status != VolumeStatus::Verified && (should_abort() || Instant::now() >= deadline) {
        observation = VolumeLegObservation {
            upload_bytes: observation.upload_bytes,
            download_bytes: observation.download_bytes,
            ..VolumeLegObservation::not_run(if should_abort() { "scan_cancelled" } else { "volume_deadline" })
        };
    }
    observation
}

fn run_bounded_leg(
    open: &mut dyn FnMut() -> Result<ConnectionStream, String>,
    host_header: &str,
    path: &str,
    should_abort: &(dyn Fn() -> bool + Sync),
) -> VolumeLegObservation {
    if should_abort() {
        return VolumeLegObservation::not_run("scan_cancelled");
    }
    let mut stream = match open() {
        Ok(stream) => stream,
        Err(error) => return VolumeLegObservation::not_run(error),
    };
    let mut observation = match socket_of(&stream).try_clone() {
        Ok(socket) => {
            run_with_socket_abort_watchdog(socket, should_abort, || Ok(long_exchange(&mut stream, host_header, path)))
                .unwrap_or_else(|err| VolumeLegObservation::not_run(err.to_string()))
        }
        Err(err) => VolumeLegObservation::not_run(err.to_string()),
    };
    stream.shutdown();
    if !should_abort() && bounded_scan_io_timeout(VOLUME_IDLE_TIMEOUT).is_ok() {
        observation.ordinary_exchange = Some(open().is_ok_and(|mut stream| {
            let answered = socket_of(&stream).try_clone().is_ok_and(|socket| {
                run_with_socket_abort_watchdog(socket, should_abort, || ordinary_exchange(&mut stream, host_header))
                    .is_ok()
            });
            stream.shutdown();
            answered
        }));
    }
    if observation.status == VolumeStatus::Verified && observation.ordinary_exchange != Some(true) {
        observation.status = VolumeStatus::NotCovered;
    }
    observation
}

fn ordinary_exchange(stream: &mut ConnectionStream, host_header: &str) -> io::Result<()> {
    arm_timeouts(stream)?;
    write_ordinary_head_request(stream, host_header)?;
    read_http_headers_io(stream, MAX_HTTP_BYTES).map(drop)
}

fn long_exchange(stream: &mut ConnectionStream, host_header: &str, path: &str) -> VolumeLegObservation {
    let mut observation = VolumeLegObservation::not_run("");
    observation.error = None;
    observation.status = VolumeStatus::NotCovered;
    if let Err(err) = arm_timeouts(stream) {
        observation.error = Some(err.to_string());
        return observation;
    }
    let mut counted = CountingStream { stream, written: 0, read: 0 };
    let result = upload(&mut counted, host_header, path).and_then(|leg| match leg {
        Leg::Covered => download(&mut counted, host_header, path),
        other => Ok(other),
    });
    observation.upload_bytes = counted.written;
    observation.download_bytes = counted.read;
    match result {
        Ok(Leg::Refused) => observation.status = VolumeStatus::Refused,
        Ok(Leg::Closed) => {}
        Ok(Leg::Covered) => {
            if observation.upload_bytes > VOLUME_LEG_BYTES && observation.download_bytes > VOLUME_LEG_BYTES {
                observation.status = VolumeStatus::Verified;
            }
        }
        Err(Failure { direction, err }) => {
            let mode = match err.kind() {
                ErrorKind::TimedOut | ErrorKind::WouldBlock => Some(StallEndMode::Silence),
                ErrorKind::ConnectionReset | ErrorKind::BrokenPipe => Some(StallEndMode::Rst),
                ErrorKind::UnexpectedEof => Some(StallEndMode::Fin),
                _ => None,
            };
            observation.status = match mode {
                Some(StallEndMode::Silence) => VolumeStatus::Stalled,
                Some(_) => VolumeStatus::Refused,
                None => VolumeStatus::NotCovered,
            };
            if mode.is_some() {
                observation.stall_direction = Some(direction);
                observation.stall_end_mode = mode;
                observation.stall_bytes = match direction {
                    StallDirection::Upload => observation.upload_bytes,
                    StallDirection::Download => observation.download_bytes,
                };
            }
            observation.error = Some(err.to_string());
        }
    }
    observation
}

enum Leg {
    Covered,
    Closed,
    Refused,
}

struct Failure {
    direction: StallDirection,
    err: io::Error,
}

fn failure(direction: StallDirection) -> impl Fn(io::Error) -> Failure {
    move |err| Failure { direction, err }
}

fn upload(stream: &mut CountingStream<'_>, host_header: &str, path: &str) -> Result<Leg, Failure> {
    let pad = "A".repeat(PAD_LINE_BYTES);
    let mut request = format!("HEAD {path} HTTP/1.1\r\nHost: {host_header}\r\nConnection: keep-alive\r\n");
    for line in 0..PAD_LINES_PER_REQUEST {
        request.push_str(&format!("X-Pad-{line}: {pad}\r\n"));
    }
    request.push_str("\r\n");
    for _ in 0..MAX_UPLOAD_REQUESTS {
        if stream.written > VOLUME_LEG_BYTES {
            break;
        }
        stream.write_all(request.as_bytes()).and_then(|()| stream.flush()).map_err(failure(StallDirection::Upload))?;
        let head = read_head(stream).map_err(failure(StallDirection::Upload))?;
        if head.status >= 400 {
            return Ok(Leg::Refused);
        }
        if head.closes {
            return Ok(Leg::Closed);
        }
    }
    Ok(if stream.written > VOLUME_LEG_BYTES { Leg::Covered } else { Leg::Closed })
}

fn download(stream: &mut CountingStream<'_>, host_header: &str, path: &str) -> Result<Leg, Failure> {
    let request = format!(
        "GET {path} HTTP/1.1\r\nHost: {host_header}\r\nAccept-Encoding: identity\r\nConnection: keep-alive\r\n\r\n"
    );
    for _ in 0..MAX_DOWNLOAD_REQUESTS {
        stream
            .write_all(request.as_bytes())
            .and_then(|()| stream.flush())
            .map_err(failure(StallDirection::Download))?;
        let head = read_head(stream).map_err(failure(StallDirection::Download))?;
        if head.status >= 400 {
            return Ok(Leg::Refused);
        }
        let complete = read_body(stream, &head).map_err(failure(StallDirection::Download))?;
        if stream.read > VOLUME_LEG_BYTES {
            return Ok(Leg::Covered);
        }
        if !complete || head.closes {
            return Ok(Leg::Closed);
        }
    }
    Ok(Leg::Closed)
}

struct Head {
    status: u16,
    closes: bool,
    content_length: Option<usize>,
    chunked: bool,
}

fn read_head(stream: &mut CountingStream<'_>) -> io::Result<Head> {
    let headers = read_http_headers_io_counted(stream)?;
    let (version, response) =
        parse_http_response_head(&headers).map_err(|error| io::Error::new(ErrorKind::InvalidData, error))?;
    let mut closes = version == http::Version::HTTP_10;
    let mut chunked = false;
    for (name, value) in &response.headers {
        if name.eq_ignore_ascii_case("connection") {
            closes |= value.split(',').any(|token| token.trim().eq_ignore_ascii_case("close"));
        } else if name.eq_ignore_ascii_case("transfer-encoding") {
            chunked |= value.to_ascii_lowercase().contains("chunked");
        }
    }
    Ok(Head { status: response.status_code, closes, content_length: parse_content_length(&headers), chunked })
}

fn read_body(stream: &mut CountingStream<'_>, head: &Head) -> io::Result<bool> {
    if matches!(head.status, 204 | 304) {
        return Ok(true);
    }
    let mut remaining = head.content_length;
    let mut tail = Vec::new();
    let mut buffer = [0u8; 4096];
    loop {
        if remaining == Some(0) {
            return Ok(true);
        }
        if stream.read > VOLUME_LEG_BYTES {
            return Ok(false);
        }
        let limit = remaining.map_or(buffer.len(), |left| left.min(buffer.len()));
        let read = stream.read(&mut buffer[..limit])?;
        if read == 0 {
            return if remaining.is_none() && !head.chunked { Ok(false) } else { Err(ErrorKind::UnexpectedEof.into()) };
        }
        remaining = remaining.map(|left| left - read);
        if head.chunked && remaining.is_none() {
            tail.extend_from_slice(&buffer[..read]);
            if tail.ends_with(b"0\r\n\r\n") {
                return Ok(true);
            }
            let keep = tail.len().saturating_sub(5);
            tail.drain(..keep);
        }
    }
}

fn read_http_headers_io_counted(stream: &mut CountingStream<'_>) -> io::Result<Vec<u8>> {
    let headers = read_http_headers_io(stream.stream, MAX_HTTP_BYTES)?;
    stream.read += headers.len();
    Ok(headers)
}

struct CountingStream<'a> {
    stream: &'a mut ConnectionStream,
    written: usize,
    read: usize,
}

impl Read for CountingStream<'_> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let read = self.stream.read(buf)?;
        self.read += read;
        Ok(read)
    }
}

impl Write for CountingStream<'_> {
    fn write(&mut self, buf: &[u8]) -> io::Result<usize> {
        let written = self.stream.write(buf)?;
        self.written += written;
        Ok(written)
    }

    fn flush(&mut self) -> io::Result<()> {
        self.stream.flush()
    }
}

fn arm_timeouts(stream: &ConnectionStream) -> io::Result<()> {
    let timeout =
        bounded_scan_io_timeout(VOLUME_IDLE_TIMEOUT).map_err(|err| io::Error::new(ErrorKind::TimedOut, err))?;
    let socket = socket_of(stream);
    socket.set_read_timeout(Some(timeout))?;
    socket.set_write_timeout(Some(timeout))
}

fn socket_of(stream: &ConnectionStream) -> &ProbeStream {
    match stream {
        ConnectionStream::Plain(socket) => socket,
        ConnectionStream::Tls(tls) => &tls.sock,
    }
}

#[cfg(test)]
mod tests {
    use std::io::{Read, Write};
    use std::net::{TcpListener, TcpStream};

    use super::*;

    const OK_EMPTY: &[u8] = b"HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n";

    fn read_request(stream: &mut TcpStream) -> Vec<u8> {
        let mut request = Vec::new();
        let mut byte = [0u8; 1];
        while !request.ends_with(b"\r\n\r\n") {
            if stream.read(&mut byte).unwrap_or(0) == 0 {
                break;
            }
            request.push(byte[0]);
        }
        request
    }

    fn run_against(long: impl FnOnce(&mut TcpStream) + Send + 'static) -> VolumeLegObservation {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = listener.local_addr().unwrap();
        let server = std::thread::spawn(move || {
            let (mut stream, _) = listener.accept().unwrap();
            long(&mut stream);
            let (mut control, _) = listener.accept().unwrap();
            let request = read_request(&mut control);
            assert!(request.len() < 256, "the control is an ordinary request");
            control.write_all(b"HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n").unwrap();
            drop(stream);
        });
        let mut open = || {
            TcpStream::connect(addr).map(|socket| ConnectionStream::Plain(socket.into())).map_err(|err| err.to_string())
        };
        let observation = run_volume_leg(&mut open, "fixture.test", "/", &|| false);
        server.join().unwrap();
        observation
    }

    fn answer_uploads(stream: &mut TcpStream) {
        let mut uploaded = 0;
        while uploaded <= VOLUME_LEG_BYTES {
            uploaded += read_request(stream).len();
            stream.write_all(OK_EMPTY).unwrap();
        }
    }

    fn body_response(declared: usize, sent: usize) -> Vec<u8> {
        let mut response = format!("HTTP/1.1 200 OK\r\nContent-Length: {declared}\r\n\r\n").into_bytes();
        response.resize(response.len() + sent, b'b');
        response
    }

    #[test]
    fn both_directions_and_the_ordinary_exchange_verify_the_leg() {
        let observation = run_against(|stream| {
            answer_uploads(stream);
            assert!(read_request(stream).starts_with(b"GET / HTTP/1.1\r\n"));
            stream.write_all(&body_response(30_000, 30_000)).unwrap();
        });
        assert_eq!(observation.status, VolumeStatus::Verified, "{observation:?}");
        assert!(observation.upload_bytes > VOLUME_LEG_BYTES);
        assert!(observation.download_bytes > VOLUME_LEG_BYTES);
        assert_eq!(observation.ordinary_exchange_label(), "ok");
        assert_eq!(observation.stall_direction, None);
    }

    #[test]
    fn silence_after_one_record_downstream_is_a_download_stall() {
        let observation = run_against(|stream| {
            answer_uploads(stream);
            read_request(stream);
            stream.write_all(&body_response(30_000, 16_384)).unwrap();
            let _ = stream.read(&mut [0; 1]);
        });
        assert_eq!(observation.status, VolumeStatus::Stalled, "{observation:?}");
        assert_eq!(observation.stall_direction, Some(StallDirection::Download));
        assert_eq!(observation.stall_end_mode, Some(StallEndMode::Silence));
        assert!(observation.stall_bytes >= 16_384 && observation.stall_bytes < VOLUME_LEG_BYTES);
        assert_eq!(observation.ordinary_exchange_label(), "ok");
    }

    #[test]
    fn unanswered_large_request_is_an_upload_stall() {
        let observation = run_against(|stream| {
            read_request(stream);
            stream.write_all(OK_EMPTY).unwrap();
            read_request(stream);
            let _ = stream.read(&mut [0; 1]);
        });
        assert_eq!(observation.status, VolumeStatus::Stalled, "{observation:?}");
        assert_eq!(observation.stall_direction, Some(StallDirection::Upload));
        assert_eq!(observation.stall_end_mode, Some(StallEndMode::Silence));
        assert!(observation.stall_bytes > 2 * 6 * PAD_LINE_BYTES);
    }

    #[test]
    fn rejection_and_early_close_are_refusals_not_stalls() {
        let rejected = run_against(|stream| {
            read_request(stream);
            stream.write_all(b"HTTP/1.1 431 Request Header Fields Too Large\r\nContent-Length: 0\r\n\r\n").unwrap();
        });
        assert_eq!(rejected.status, VolumeStatus::Refused, "{rejected:?}");
        assert_eq!(rejected.stall_end_mode, None);

        let closed = run_against(|stream| {
            answer_uploads(stream);
            read_request(stream);
            stream.write_all(&body_response(30_000, 8_000)).unwrap();
            stream.shutdown(std::net::Shutdown::Write).unwrap();
        });
        assert_eq!(closed.status, VolumeStatus::Refused, "{closed:?}");
        assert_eq!(closed.stall_direction, Some(StallDirection::Download));
        assert_eq!(closed.stall_end_mode, Some(StallEndMode::Fin));
    }

    #[test]
    fn a_drip_fed_body_ends_at_the_leg_budget_without_a_stall_claim() {
        let started = std::time::Instant::now();
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = listener.local_addr().unwrap();
        let server = std::thread::spawn(move || {
            let (mut stream, _) = listener.accept().unwrap();
            answer_uploads(&mut stream);
            read_request(&mut stream);
            stream.write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 30000\r\n\r\n").unwrap();
            while stream.write_all(b"b").is_ok() {
                std::thread::sleep(Duration::from_millis(500));
            }
        });
        let mut open = || {
            TcpStream::connect(addr).map(|socket| ConnectionStream::Plain(socket.into())).map_err(|err| err.to_string())
        };
        let observation = with_scan_io_deadline(Some(started + Duration::from_secs(6)), || {
            run_volume_leg(&mut open, "fixture.test", "/", &|| false)
        });
        server.join().unwrap();
        assert!(started.elapsed() < Duration::from_secs(9), "{:?}", started.elapsed());
        assert_eq!(observation.status, VolumeStatus::NotRun, "{observation:?}");
        assert_eq!(observation.stall_end_mode, None);
        assert_eq!(observation.error.as_deref(), Some("volume_deadline"));
    }

    #[test]
    fn small_responses_leave_the_download_not_covered() {
        let observation = run_against(|stream| {
            answer_uploads(stream);
            for _ in 0..MAX_DOWNLOAD_REQUESTS {
                read_request(stream);
                stream.write_all(&body_response(100, 100)).unwrap();
            }
        });
        assert_eq!(observation.status, VolumeStatus::NotCovered, "{observation:?}");
        assert!(observation.download_bytes < VOLUME_LEG_BYTES);
        assert_eq!(observation.ordinary_exchange_label(), "ok");
    }
}
