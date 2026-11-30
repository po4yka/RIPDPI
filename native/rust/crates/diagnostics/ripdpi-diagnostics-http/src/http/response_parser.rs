use std::io::{self, ErrorKind, Read};

use super::response_head::parse_http_response_head;
use super::{HttpBodyFraming, HttpResponse, HttpResponseDecoder, HttpResponseEvent};
use crate::transport::ConnectionStream;

pub fn read_http_response(stream: &mut ConnectionStream, max_bytes: usize) -> Result<HttpResponse, String> {
    read_http_response_io(stream, max_bytes).map_err(|error| error.to_string())
}

pub(super) fn read_http_response_io(stream: &mut ConnectionStream, max_bytes: usize) -> io::Result<HttpResponse> {
    let mut decoder = HttpResponseDecoder::new("GET", max_bytes).map_err(invalid_response)?;
    let mut response = None;
    let mut input = [0u8; 8192];
    loop {
        match decoder.next_event().map_err(invalid_response)? {
            HttpResponseEvent::NeedInput => {
                let count = stream.read(&mut input[..decoder.input_capacity()])?;
                if count == 0 {
                    decoder.finish_input();
                } else {
                    decoder.feed(&input[..count]).map_err(invalid_response)?;
                }
            }
            HttpResponseEvent::Head(head, framing) => {
                if matches!(framing, HttpBodyFraming::Length(length) if length > max_bytes as u64) {
                    return Err(invalid_response("response_too_large"));
                }
                if !matches!(head.status_code, 204 | 205 | 304)
                    && head.headers.get("content-encoding").is_some_and(|coding| {
                        coding
                            .split(',')
                            .map(|value| value.trim_matches([' ', '\t']))
                            .filter(|value| !value.is_empty())
                            .any(|value| !value.eq_ignore_ascii_case("identity"))
                    })
                {
                    return Err(invalid_response("unsupported_content_encoding"));
                }
                response = Some(head);
            }
            HttpResponseEvent::Data(data) => {
                let response = response.as_mut().ok_or_else(|| invalid_response("response_missing_headers"))?;
                if data.len() > max_bytes.saturating_sub(response.body.len()) {
                    return Err(invalid_response("response_too_large"));
                }
                response.body.extend_from_slice(&data);
            }
            HttpResponseEvent::Complete => return response.ok_or_else(|| invalid_response("response_missing_headers")),
        }
    }
}

fn invalid_response(message: &'static str) -> io::Error {
    io::Error::new(ErrorKind::InvalidData, message)
}

pub fn read_http_headers(stream: &mut ConnectionStream, max_bytes: usize) -> Result<Vec<u8>, String> {
    read_http_headers_io(stream, max_bytes).map_err(|error| error.to_string())
}

pub fn read_http_headers_io(stream: &mut ConnectionStream, max_bytes: usize) -> io::Result<Vec<u8>> {
    let mut bytes = Vec::new();
    let mut byte = [0u8; 1];
    let mut informational = 0;
    for _ in 0..max_bytes {
        if stream.read(&mut byte)? == 0 {
            return Err(io::Error::new(
                ErrorKind::UnexpectedEof,
                if bytes.is_empty() { "unexpected eof" } else { "response_missing_headers" },
            ));
        }
        bytes.push(byte[0]);
        if bytes.ends_with(b"\r\n\r\n") {
            let (_, response) =
                parse_http_response_head(&bytes).map_err(|error| io::Error::new(ErrorKind::InvalidData, error))?;
            if (100..200).contains(&response.status_code) {
                if response.status_code == 101 || informational == super::response_decoder::MAX_INFORMATIONAL {
                    return Err(io::Error::new(ErrorKind::InvalidData, "invalid_framing"));
                }
                informational += 1;
                bytes.clear();
                continue;
            }
            return Ok(bytes);
        }
    }
    Err(io::Error::new(ErrorKind::InvalidData, "response_too_large"))
}
