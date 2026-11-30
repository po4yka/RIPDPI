use std::collections::HashMap;

use http::{HeaderMap, Method, Version, header::TRANSFER_ENCODING};

use super::HttpResponse;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum HttpBodyFraming {
    Length(u64),
    Chunked,
    Eof,
}

#[cfg(test)]
pub(super) fn response_content_length(headers: &[u8]) -> Result<Option<usize>, String> {
    let (headers, version, _) = parsed_head(headers)?;
    match response_framing(&headers, version, 200, &http::Method::GET).map_err(str::to_string)? {
        HttpBodyFraming::Length(length) => usize::try_from(length).map(Some).map_err(|_| "invalid_framing".to_string()),
        _ => Ok(None),
    }
}

pub fn parse_http_response(headers: &[u8], body: Vec<u8>) -> Result<HttpResponse, String> {
    let (_, _, mut response) = parsed_head(headers)?;
    response.body = body;
    Ok(response)
}

pub fn parse_http_response_head(headers: &[u8]) -> Result<(http::Version, HttpResponse), String> {
    let (headers, version, response) = parsed_head(headers)?;
    response_framing(&headers, version, response.status_code, &http::Method::HEAD).map_err(str::to_string)?;
    Ok((version, response))
}

pub(super) fn parsed_head(bytes: &[u8]) -> Result<(http::HeaderMap, http::Version, HttpResponse), String> {
    let mut terminated = bytes.to_vec();
    if !terminated.ends_with(b"\r\n") {
        terminated.extend_from_slice(b"\r\n");
    }
    if !terminated.ends_with(b"\r\n\r\n") {
        terminated.extend_from_slice(b"\r\n");
    }
    let mut fields = [httparse::EMPTY_HEADER; 128];
    let mut parsed = httparse::Response::new(&mut fields);
    if !parsed.parse(&terminated).map_err(|_| "invalid_framing")?.is_complete() {
        return Err("response_missing_headers".to_string());
    }
    let status_code = parsed.code.filter(|status| (100..=599).contains(status)).ok_or("invalid_framing")?;
    let mut headers = http::HeaderMap::new();
    let mut display = HashMap::<String, String>::new();
    for field in parsed.headers.iter() {
        let name = http::HeaderName::from_bytes(field.name.as_bytes()).map_err(|_| "invalid_framing")?;
        let value = http::HeaderValue::from_bytes(field.value).map_err(|_| "invalid_framing")?;
        let text = String::from_utf8_lossy(field.value);
        display
            .entry(name.to_string())
            .and_modify(|old| {
                old.push_str(", ");
                old.push_str(&text);
            })
            .or_insert_with(|| text.into_owned());
        headers.append(name, value);
    }
    Ok((
        headers,
        if parsed.version == Some(0) { http::Version::HTTP_10 } else { http::Version::HTTP_11 },
        HttpResponse {
            status_code,
            reason: parsed.reason.unwrap_or_default().to_string(),
            headers: display,
            body: Vec::new(),
        },
    ))
}

pub(super) fn response_framing(
    headers: &HeaderMap,
    version: Version,
    status: u16,
    method: &Method,
) -> Result<HttpBodyFraming, &'static str> {
    let mut length = None;
    for value in headers.get_all(http::header::CONTENT_LENGTH) {
        for part in value.to_str().map_err(|_| "invalid_framing")?.split(',') {
            let part = part.trim();
            if part.is_empty() || !part.bytes().all(|byte| byte.is_ascii_digit()) {
                return Err("invalid_framing");
            }
            let parsed = part.parse::<u64>().map_err(|_| "invalid_framing")?;
            if parsed > i64::MAX as u64 || length.is_some_and(|old| old != parsed) {
                return Err("invalid_framing");
            }
            length = Some(parsed);
        }
    }
    let mut transfer = headers.get_all(TRANSFER_ENCODING).iter();
    if let Some(value) = transfer.next() {
        if length.is_some() {
            return Err("invalid_framing");
        }
        if method == Method::HEAD {
            if version == Version::HTTP_10 || status < 200 || status == 204 || !valid_head_transfer_codings(headers) {
                return Err("invalid_framing");
            }
            return Ok(HttpBodyFraming::Length(0));
        }
        if transfer.next().is_some() || !value.as_bytes().eq_ignore_ascii_case(b"chunked") {
            return Err("invalid_framing");
        }
        return Ok(if matches!(status, 204 | 205 | 304) {
            HttpBodyFraming::Length(0)
        } else {
            HttpBodyFraming::Chunked
        });
    }
    if method == Method::HEAD || matches!(status, 204 | 205 | 304) {
        return Ok(HttpBodyFraming::Length(0));
    }
    Ok(length.map_or(HttpBodyFraming::Eof, HttpBodyFraming::Length))
}

fn valid_head_transfer_codings(headers: &HeaderMap) -> bool {
    let mut found_coding = false;
    let mut seen_chunked = false;
    for value in headers.get_all(TRANSFER_ENCODING) {
        let mut remaining = value.as_bytes().trim_ascii_start();
        while !remaining.is_empty() {
            let (coding, rest) = split_token(remaining);
            remaining = rest.trim_ascii_start();
            if !coding.is_empty() {
                found_coding = true;
                let chunked = coding.eq_ignore_ascii_case(b"chunked");
                if chunked && std::mem::replace(&mut seen_chunked, true) {
                    return false;
                }
                while let Some(parameter) = remaining.strip_prefix(b";") {
                    if chunked {
                        return false;
                    }
                    let Some(rest) = consume_transfer_parameter(parameter) else { return false };
                    remaining = rest.trim_ascii_start();
                }
            }
            if remaining.is_empty() {
                break;
            }
            let Some(rest) = remaining.strip_prefix(b",") else { return false };
            remaining = rest.trim_ascii_start();
        }
    }
    found_coding
}

fn consume_transfer_parameter(input: &[u8]) -> Option<&[u8]> {
    let (name, rest) = split_token(input.trim_ascii_start());
    if name.is_empty() {
        return None;
    }
    let value = rest.trim_ascii_start().strip_prefix(b"=")?.trim_ascii_start();
    if let Some(quoted) = value.strip_prefix(b"\"") {
        return after_quoted_string(quoted);
    }
    let (token, rest) = split_token(value);
    (!token.is_empty()).then_some(rest)
}

fn after_quoted_string(mut input: &[u8]) -> Option<&[u8]> {
    while let Some((&byte, rest)) = input.split_first() {
        input = match byte {
            b'"' => return Some(rest),
            b'\\' => rest.split_first()?.1,
            _ => rest,
        };
    }
    None
}

fn split_token(input: &[u8]) -> (&[u8], &[u8]) {
    let length =
        input.iter().take_while(|&&byte| byte.is_ascii_alphanumeric() || b"!#$%&'*+-.^_`|~".contains(&byte)).count();
    input.split_at(length)
}
