use std::io::{self, ErrorKind, Read, Write};
use std::time::{Duration, Instant};

use ripdpi_diagnostics_contracts::util::{active_scan_io_deadline, bounded_scan_io_timeout, with_scan_io_deadline};

use crate::http::{
    HttpBodyFraming, HttpResponseDecoder, HttpResponseEvent, parse_http_response_head, read_http_headers_io,
};
use crate::transport::{ConnectionStream, ProbeStream, run_with_socket_abort_watchdog};
use crate::util::{MAX_HTTP_BYTES, fat_threshold_reached};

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
    pub responses: usize,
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
            responses: 0,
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
    let control_passed = observation.ordinary_exchange == Some(true);
    let stall_confirmed =
        control_passed && observation.responses >= 1 && fat_threshold_reached(observation.stall_bytes);
    if (observation.status == VolumeStatus::Verified && !control_passed)
        || (observation.status == VolumeStatus::Stalled && !stall_confirmed)
    {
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
    let mut counted = CountingStream { stream, written: 0, read: 0, responses: 0 };
    let result = upload(&mut counted, host_header, path).and_then(|leg| match leg {
        Leg::Covered => download(&mut counted, host_header, path),
        other => Ok(other),
    });
    observation.upload_bytes = counted.written;
    observation.download_bytes = counted.read;
    observation.responses = counted.responses;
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
        let end = read_get_response(stream).map_err(failure(StallDirection::Download))?;
        if end.status >= 400 {
            return Ok(Leg::Refused);
        }
        if stream.read > VOLUME_LEG_BYTES {
            return Ok(Leg::Covered);
        }
        if !end.complete || end.closes {
            return Ok(Leg::Closed);
        }
    }
    Ok(Leg::Closed)
}

struct Head {
    status: u16,
    closes: bool,
}

fn read_head(stream: &mut CountingStream<'_>) -> io::Result<Head> {
    let headers = read_http_headers_io_counted(stream)?;
    let (version, response) =
        parse_http_response_head(&headers).map_err(|error| io::Error::new(ErrorKind::InvalidData, error))?;
    stream.responses += 1;
    Ok(Head { status: response.status_code, closes: closes(version, &response.headers) })
}

fn closes(version: http::Version, headers: &std::collections::HashMap<String, String>) -> bool {
    version == http::Version::HTTP_10
        || headers.iter().any(|(name, value)| {
            name.eq_ignore_ascii_case("connection")
                && value.split(',').any(|token| token.trim().eq_ignore_ascii_case("close"))
        })
}

struct ResponseEnd {
    status: u16,
    closes: bool,
    complete: bool,
}

const HTTP_10_PREFIX: &[u8] = b"HTTP/1.0";

fn read_get_response(stream: &mut CountingStream<'_>) -> io::Result<ResponseEnd> {
    let invalid = |error: &'static str| io::Error::new(ErrorKind::InvalidData, error);
    let mut decoder = HttpResponseDecoder::new("GET", MAX_HTTP_BYTES).map_err(invalid)?;
    let mut end = None;
    let mut eof = false;
    // The decoder's head omits the HTTP version; an HTTP/1.0 response closes unless it says keep-alive.
    let mut status_prefix = Vec::with_capacity(HTTP_10_PREFIX.len());
    let mut buffer = [0u8; 8192];
    loop {
        let event =
            decoder.next_event().map_err(|error| if eof { ErrorKind::UnexpectedEof.into() } else { invalid(error) })?;
        match event {
            HttpResponseEvent::NeedInput => {
                if stream.read > VOLUME_LEG_BYTES
                    && let Some(end) = end.take()
                {
                    return Ok(end);
                }
                let read = stream.read(&mut buffer[..decoder.input_capacity().min(8192)])?;
                if read == 0 {
                    eof = true;
                    decoder.finish_input();
                } else {
                    let missing = HTTP_10_PREFIX.len() - status_prefix.len();
                    status_prefix.extend_from_slice(&buffer[..read.min(missing)]);
                    decoder.feed(&buffer[..read]).map_err(invalid)?;
                }
            }
            HttpResponseEvent::Head(response, framing) => {
                stream.responses += 1;
                let version =
                    if status_prefix == HTTP_10_PREFIX { http::Version::HTTP_10 } else { http::Version::HTTP_11 };
                let closes = framing == HttpBodyFraming::Eof || closes(version, &response.headers);
                let head = ResponseEnd { status: response.status_code, closes, complete: false };
                if head.status >= 400 {
                    return Ok(head);
                }
                end = Some(head);
            }
            HttpResponseEvent::Data(_) => {}
            HttpResponseEvent::Complete => {
                let mut end = end.ok_or_else(|| io::Error::from(ErrorKind::UnexpectedEof))?;
                end.complete = true;
                return Ok(end);
            }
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
    responses: usize,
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
        run_against_with(true, long)
    }

    fn run_against_with(
        answer_control: bool,
        long: impl FnOnce(&mut TcpStream) + Send + 'static,
    ) -> VolumeLegObservation {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = listener.local_addr().unwrap();
        let server = std::thread::spawn(move || {
            let (mut stream, _) = listener.accept().unwrap();
            long(&mut stream);
            let (mut control, _) = listener.accept().unwrap();
            let request = read_request(&mut control);
            assert!(request.len() < 256, "the control is an ordinary request");
            if answer_control {
                control.write_all(b"HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n").unwrap();
            }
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
    fn unanswered_request_past_the_threshold_is_an_upload_stall() {
        let observation = run_against(|stream| {
            for _ in 0..2 {
                read_request(stream);
                stream.write_all(OK_EMPTY).unwrap();
            }
            read_request(stream);
            let _ = stream.read(&mut [0; 1]);
        });
        assert_eq!(observation.status, VolumeStatus::Stalled, "{observation:?}");
        assert_eq!(observation.stall_direction, Some(StallDirection::Upload));
        assert_eq!(observation.stall_end_mode, Some(StallEndMode::Silence));
        assert_eq!(observation.responses, 2);
        assert!(observation.stall_bytes > 3 * PAD_LINES_PER_REQUEST * PAD_LINE_BYTES);
    }

    #[test]
    fn silence_on_the_first_request_or_before_the_threshold_is_not_a_confirmed_stall() {
        let first = run_against(|stream| {
            read_request(stream);
            let _ = stream.read(&mut [0; 1]);
        });
        assert_eq!(first.status, VolumeStatus::NotCovered, "{first:?}");
        assert_eq!(first.responses, 0);
        assert_eq!(first.stall_end_mode, Some(StallEndMode::Silence));

        let early = run_against(|stream| {
            read_request(stream);
            stream.write_all(OK_EMPTY).unwrap();
            read_request(stream);
            let _ = stream.read(&mut [0; 1]);
        });
        assert_eq!(early.status, VolumeStatus::NotCovered, "{early:?}");
        assert!(early.stall_bytes < 16 * 1024 - 2 * 1024);
    }

    #[test]
    fn a_stall_without_a_passing_control_is_not_covered() {
        let observation = run_against_with(false, |stream| {
            answer_uploads(stream);
            read_request(stream);
            stream.write_all(&body_response(30_000, 16_384)).unwrap();
            let _ = stream.read(&mut [0; 1]);
        });
        assert_eq!(observation.ordinary_exchange_label(), "failed");
        assert_eq!(observation.status, VolumeStatus::NotCovered, "{observation:?}");
        assert_eq!(observation.stall_direction, Some(StallDirection::Download));
    }

    #[test]
    fn chunked_bodies_with_extensions_and_trailers_end_at_the_last_chunk() {
        let observation = run_against(|stream| {
            answer_uploads(stream);
            read_request(stream);
            let chunked = b"HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n\
                10;ext=1\r\nabcdefghijk0\r\n\r\n\r\n0\r\nX-Trailer: t\r\n\r\n";
            stream.write_all(chunked).unwrap();
            assert!(read_request(stream).starts_with(b"GET / HTTP/1.1\r\n"), "the next GET stays in sync");
            stream.write_all(&body_response(30_000, 30_000)).unwrap();
        });
        assert_eq!(observation.status, VolumeStatus::Verified, "{observation:?}");
        assert_eq!(observation.responses, 4 + 2, "four padded HEADs and two GETs");
    }

    #[test]
    fn an_http_10_get_response_closes_the_leg_instead_of_refusing_it() {
        let observation = run_against(|stream| {
            answer_uploads(stream);
            read_request(stream);
            stream.write_all(b"HTTP/1.0 200 OK\r\nContent-Length: 4\r\n\r\nbody").unwrap();
        });
        assert_eq!(observation.status, VolumeStatus::NotCovered, "{observation:?}");
        assert_eq!(observation.stall_end_mode, None);
        assert_eq!(observation.responses, 4 + 1, "four padded HEADs and one GET");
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
