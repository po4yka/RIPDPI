use super::*;
use crate::types::{
    MH_DMIX, MH_HMIX, MH_HOSTEXTRASPACE, MH_HOSTPAD, MH_HOSTTAB, MH_METHODEOL, MH_METHODSPACE, MH_SPACE, MH_UNIXEOL,
};

#[test]
fn parse_http_extracts_host_and_port() {
    let request = b"GET / HTTP/1.1\r\nHost: example.com:8080\r\n\r\n";
    let parsed = parse_http(request).expect("parse http host header");

    assert_eq!(parsed.host, b"example.com");
    assert_eq!(parsed.port, 8080);
}

#[test]
fn http_marker_info_tracks_method_host_and_port() {
    let request = b"\r\nGET / HTTP/1.1\r\nHost: example.com:8080\r\n\r\n";
    let markers = http_marker_info(request).expect("parse http markers");

    assert_eq!(markers.method_start, 2);
    assert_eq!(&request[markers.host_start..markers.host_end], b"example.com");
    assert_eq!(markers.port, 8080);
}

#[test]
fn http_marker_info_handles_ipv6_host_literals() {
    let request = b"GET / HTTP/1.1\r\nHost: [::1]:8080\r\n\r\n";
    let markers = http_marker_info(request).expect("parse ipv6 http markers");

    assert_eq!(&request[markers.host_start..markers.host_end], b"::1");
    assert_eq!(markers.port, 8080);
}

#[test]
fn second_level_domain_span_matches_structural_labels() {
    assert_eq!(second_level_domain_span(b"sub.example.com"), Some((4, 11)));
    assert_eq!(second_level_domain_span(b"example.com"), Some((0, 7)));
    assert_eq!(second_level_domain_span(b"localhost"), None);
}

#[test]
fn is_http_range_boundaries() {
    let connect = b"CONNECT host:443 HTTP/1.1\r\nHost: host\r\n\r\n";
    assert!(is_http(connect));
    let shifted = b"\nGET / HTTP/1.1\r\nHost: example.com\r\n\r\n";
    assert!(is_http(shifted));
    let trace = b"TRACE / HTTP/1.1\r\nHost: example.com\r\n\r\n";
    assert!(is_http(trace));
    let below = b"BELOW / HTTP/1.1\r\nHost: example.com\r\n\r\n";
    assert!(!is_http(below));
    let above = b"UPDATE / HTTP/1.1\r\nHost: e.com\r\n\r\n";
    assert!(!is_http(above));
}

#[test]
fn get_http_code_range_boundaries() {
    assert_eq!(get_http_code(b"HTTP/1.1 100 Continue\r\n\r\n"), Some(100));
    assert_eq!(get_http_code(b"HTTP/1.1 511 Not Extended\r\n\r\n"), Some(511));
    assert_eq!(get_http_code(b"HTTP/1.1 099 Below\r\n\r\n"), None);
    assert_eq!(get_http_code(b"HTTP/1.1 512 Above\r\n\r\n"), None);
}

#[test]
fn http_redirect_detection_uses_host_suffix() {
    let request = b"GET / HTTP/1.1\r\nHost: api.example.com\r\n\r\n";
    let redirect = b"HTTP/1.1 302 Found\r\nLocation: https://login.other.net/path\r\n\r\n";
    let same_site = b"HTTP/1.1 302 Found\r\nLocation: https://cdn.example.com/path\r\n\r\n";

    assert!(is_http_redirect(request, redirect));
    assert!(is_http_redirect(request, same_site));
}

#[test]
fn is_http_redirect_detects_sibling_host() {
    let req = b"GET / HTTP/1.1\r\nHost: sub.example.com\r\n\r\n";
    let same = b"HTTP/1.1 302 Found\r\nLocation: https://other.example.com/page\r\n\r\n";
    assert!(is_http_redirect(req, same));
    let diff = b"HTTP/1.1 302 Found\r\nLocation: https://sub.other.net/page\r\n\r\n";
    assert!(is_http_redirect(req, diff));
}

#[test]
fn redirect_requires_a_different_dns_site() {
    let req = b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n";
    let response = |location: &str| format!("HTTP/1.1 302 Found\r\nLocation: {location}\r\n\r\n");
    assert!(!is_http_redirect(req, response("/login").as_bytes()));
    assert!(!is_http_redirect(req, response("HTTPS://CDN.Example.Com:443/login").as_bytes()));
    assert!(is_http_redirect(req, response("https://notexample.com/login").as_bytes()));
    assert!(is_http_redirect(req, response("//other.net/login").as_bytes()));
    assert!(!is_http_redirect(req, response("https://cdn.example.com/login").as_bytes()));
    let uk_req = b"GET / HTTP/1.1\r\nHost: bank.co.uk\r\n\r\n";
    assert!(is_http_redirect(uk_req, response("https://evil.co.uk/login").as_bytes()));
}

#[test]
fn redirect_compares_ipv6_literals_by_address() {
    for (source, location, changes_host) in [
        ("[2001:db8::1]:8080", "https://[2001:0DB8:0:0:0:0:0:1]:443/login", false),
        ("[2001:0DB8:0:0:0:0:0:1]", "//[2001:db8::1]/login", false),
        ("[2001:db8::1]", "http://[2001:db8::2]/login", true),
        ("[::ffff:192.0.2.1]", "https://[::ffff:c000:201]/", false),
        ("[::ffff:192.0.2.1]", "https://192.0.2.1/", true),
        ("192.0.2.1", "https://[::ffff:192.0.2.1]/", true),
        ("[2001:db8::1]", "/login", false),
    ] {
        let request = format!("GET / HTTP/1.1\r\nHost: {source}\r\n\r\n");
        let response = format!("HTTP/1.1 302 Found\r\nLocation: {location}\r\n\r\n");
        assert_eq!(is_http_redirect(request.as_bytes(), response.as_bytes()), changes_host, "{source} -> {location}");
    }
}

#[test]
fn parse_http_ipv6_host_bracket() {
    let request = b"GET / HTTP/1.1\r\nHost: [::1]:8080\r\n\r\n";
    let parsed = parse_http(request).expect("parse ipv6 host");
    assert_eq!(parsed.host, b"::1");
    assert_eq!(parsed.port, 8080);
}

#[test]
fn mod_http_like_c_applies_header_and_domain_mixing() {
    let input = b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n";
    let mutation = mod_http_like_c(input, MH_HMIX | MH_DMIX);
    let output = std::str::from_utf8(&mutation.bytes).expect("http mutation utf8");

    assert_eq!(mutation.rc, 0);
    assert!(output.contains("\r\nhOsT: ExAmPlE.CoM\r\n"));
}

#[test]
fn mod_http_like_c_applies_unix_eol_with_user_agent_padding() {
    let input = b"GET / HTTP/1.1\r\nHost: example.com\r\nUser-Agent: agent\r\n\r\n";
    let mutation = mod_http_like_c(input, MH_UNIXEOL);
    let output = std::str::from_utf8(&mutation.bytes).expect("http mutation utf8");

    assert_eq!(mutation.rc, 0);
    assert_eq!(mutation.bytes.len(), input.len());
    assert_eq!(output, "GET / HTTP/1.1\nHost: example.com\nUser-Agent: agent    \n\n");
}

#[test]
fn mod_http_like_c_method_eol_preserves_user_agent_without_spare_whitespace() {
    let body = b"\0Host: body.example\r\n";
    for user_agent in ["", "a", "ab", "agent", "agent/1.0 (test)", "agent ", "agent\t"] {
        let mut input = format!(
            "POST / HTTP/1.1\r\nHost: example.com\r\nUser-Agent: {user_agent}\r\nContent-Length: {}\r\n\r\n",
            body.len()
        )
        .into_bytes();
        input.extend_from_slice(body);

        let mutation = mod_http_like_c(&input, MH_METHODEOL);

        assert_eq!(mutation.bytes, input, "User-Agent: {user_agent:?}");
        assert_eq!(mutation.rc, -1, "User-Agent: {user_agent:?}");
    }
}

#[test]
fn mod_http_like_c_method_eol_reclaims_only_optional_user_agent_whitespace() {
    for whitespace in ["  ", "\t\t", " \t", "\t "] {
        let input = format!(
            "POST / HTTP/1.1\r\nHost: example.com\r\nUser-Agent: agent/1.0 (test){whitespace}\r\nContent-Length: 4\r\n\r\nBODY"
        );
        let mutation = mod_http_like_c(input.as_bytes(), MH_METHODEOL);

        assert_eq!(mutation.rc, 0, "whitespace {whitespace:?}");
        assert_eq!(mutation.bytes.len(), input.len());
        assert_eq!(
            mutation.bytes,
            b"\r\nPOST / HTTP/1.1\r\nHost: example.com\r\nUser-Agent: agent/1.0 (test)\r\nContent-Length: 4\r\n\r\nBODY"
        );
    }
}

#[test]
fn mod_http_like_c_method_eol_declines_already_prefixed_requests() {
    for prefix in ["\r\n", "\n"] {
        let input = format!(
            "{prefix}POST / HTTP/1.1\r\nHost: example.com\r\nUser-Agent: agent  \r\nContent-Length: 4\r\n\r\nBODY"
        );
        let markers = http_marker_info(input.as_bytes()).expect("original HTTP markers");
        let head_end = http_request_head_end(input.as_bytes()).expect("original complete head");

        let mutation = mod_http_like_c(input.as_bytes(), MH_METHODEOL);

        assert_eq!(mutation.bytes, input.as_bytes(), "prefix {prefix:?}");
        assert_eq!(mutation.rc, -1, "prefix {prefix:?}");
        assert_eq!(http_marker_info(&mutation.bytes), Some(markers));
        assert_eq!(http_request_head_end(&mutation.bytes), Some(head_end));
    }
}

#[test]
fn mod_http_like_c_best_effort_skips_eol_mutations_without_user_agent() {
    let input = b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n";
    let mutation = mod_http_like_c(input, MH_UNIXEOL | MH_METHODEOL);

    assert_eq!(mutation.rc, -1);
    assert_eq!(mutation.bytes, input);
}

#[test]
fn mod_http_like_c_keeps_pipeline_order_for_safe_and_aggressive_mutations() {
    let input = b"GET / HTTP/1.1\r\nHost: example.com\r\nUser-Agent: agent\r\n\r\n";
    let mutation = mod_http_like_c(input, MH_HMIX | MH_DMIX | MH_SPACE | MH_UNIXEOL | MH_METHODEOL);
    let output = std::str::from_utf8(&mutation.bytes).expect("http mutation utf8");

    assert_eq!(mutation.rc, 0);
    assert!(output.starts_with("\r\nGET / HTTP/1.1\n"));
    assert!(output.contains("\nhOsT:ExAmPlE.CoM\t\n"));
    assert!(output.contains("\nUser-Agent: agent  \n\n"));
}

#[test]
fn mod_http_like_c_remove_spaces_keeps_ipv6_host_bracket() {
    let input = b"GET / HTTP/1.1\r\nHost: [::1]:8080\r\n\r\n";
    let mutation = mod_http_like_c(input, MH_SPACE);

    assert_eq!(mutation.rc, 0);
    assert_eq!(mutation.bytes, b"GET / HTTP/1.1\r\nHost:[::1]:8080\t\r\n\r\n");
    let markers = http_marker_info(&mutation.bytes).expect("reparse mutated request");
    assert_eq!(&mutation.bytes[markers.host_start..markers.host_end], b"::1");
    assert_eq!(markers.port, 8080);
}

#[test]
fn mod_http_like_c_remove_spaces_keeps_colon_after_whitespace_before_it() {
    for (input, expected) in [
        (&b"GET / HTTP/1.1\r\nHost :example.com\r\n\r\n"[..], &b"GET / HTTP/1.1\r\nHost :example.com\r\n\r\n"[..]),
        (b"GET / HTTP/1.1\r\nHost\t: example.com\r\n\r\n", b"GET / HTTP/1.1\r\nHost\t:example.com\t\r\n\r\n"),
    ] {
        let mutation = mod_http_like_c(input, MH_SPACE);

        assert_eq!(mutation.bytes, expected, "{:?}", String::from_utf8_lossy(input));
        let markers = http_marker_info(&mutation.bytes).expect("reparse mutated request");
        assert_eq!(&mutation.bytes[markers.host_start..markers.host_end], b"example.com");
    }
}

#[test]
fn mod_http_like_c_applies_method_space() {
    let input = b"GET / HTTP/1.1\r\nHost: example.com\r\nUser-Agent: agent\r\n\r\n";
    let mutation = mod_http_like_c(input, MH_METHODSPACE);
    let output = std::str::from_utf8(&mutation.bytes).expect("http mutation utf8");

    assert_eq!(mutation.rc, 0);
    assert!(output.starts_with("GET  / HTTP/1.1\r\n"));
}

#[test]
fn mod_http_like_c_applies_host_pad() {
    let input = b"GET / HTTP/1.1\r\nHost: example.com\r\nUser-Agent: agent\r\n\r\n";
    let mutation = mod_http_like_c(input, MH_HOSTPAD);
    let output = std::str::from_utf8(&mutation.bytes).expect("http mutation utf8");

    assert_eq!(mutation.rc, 0);
    assert!(output.contains("X-Pad: 01234567890123456789012345678901\r\n"));
}

#[test]
fn mod_http_like_c_host_pad_after_unix_eol_keeps_last_header_intact() {
    let input = b"GET / HTTP/1.1\r\nHost: example.com\r\nUser-Agent: agent\r\nAccept: */*\r\n\r\n";
    let mutation = mod_http_like_c(input, MH_UNIXEOL | MH_HOSTPAD);
    let output = std::str::from_utf8(&mutation.bytes).expect("http mutation utf8");

    assert_eq!(mutation.rc, 0);
    assert!(output.ends_with("\nAccept: */*\nX-Pad: 01234567890123456789012345678901\n\n"), "{output:?}");
}

#[test]
fn mod_http_like_c_applies_host_extra_space() {
    let input = b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n";
    let mutation = mod_http_like_c(input, MH_HOSTEXTRASPACE);
    let output = std::str::from_utf8(&mutation.bytes).expect("http mutation utf8");

    assert_eq!(mutation.rc, 0);
    assert!(output.contains("Host : example.com"));
}

#[test]
fn mod_http_like_c_applies_host_tab() {
    let input = b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n";
    let mutation = mod_http_like_c(input, MH_HOSTTAB);
    let output = std::str::from_utf8(&mutation.bytes).expect("http mutation utf8");

    assert_eq!(mutation.rc, 0);
    assert!(output.contains("Host:\texample.com"));
}

#[test]
fn host_whitespace_mutations_keep_the_host_parseable() {
    let input = b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n";
    for (flags, expected) in [
        (MH_HOSTEXTRASPACE, &b"Host : example.com"[..]),
        (MH_HOSTTAB, b"Host:\texample.com"),
        (MH_HOSTEXTRASPACE | MH_HOSTTAB, b"Host :\texample.com"),
    ] {
        let mutation = mod_http_like_c(input, flags);
        assert_eq!(mutation.rc, 0, "flags {flags}");
        assert!(mutation.bytes.windows(expected.len()).any(|window| window == expected), "flags {flags}");
        let markers = http_marker_info(&mutation.bytes).expect("reparse mutated request");
        assert_eq!(&mutation.bytes[markers.host_start..markers.host_end], b"example.com", "flags {flags}");
    }
}

#[test]
fn parse_http_ignores_host_in_body() {
    // F-005: Host header in the body must NOT be picked up.
    let request = b"GET / HTTP/1.1\r\nHost: real.com\r\n\r\n\nHost: evil.com\r\n";
    let parsed = parse_http(request).expect("should parse real host");
    assert_eq!(parsed.host, b"real.com");
}

#[test]
fn lf_headers_do_not_extract_or_mutate_host_from_body() {
    let body = b"\nHost: Body.Example\r\n\r\nAAAAAAAAAAAAAAAAAAAA";
    let mut request = format!("POST / HTTP/1.0\nContent-Length: {}\nUser-Agent: abcdef\n\n", body.len()).into_bytes();
    request.extend_from_slice(body);

    assert!(parse_http(&request).is_none());
    for flags in [MH_HMIX, MH_DMIX, MH_SPACE, MH_HOSTEXTRASPACE, MH_HOSTTAB] {
        assert_eq!(mod_http_like_c(&request, flags).bytes, request, "flags {flags}");
    }
}

#[test]
fn redirect_ignores_location_in_body() {
    // F-006: Location header in the body must NOT be picked up.
    let req = b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n";
    let resp =
        b"HTTP/1.1 302 Found\r\nLocation: https://cdn.example.com/ok\r\n\r\n\nLocation: https://evil.net/redir\r\n";
    assert!(!is_http_redirect(req, resp));
}

proptest::proptest! {
    #[test]
    fn parse_http_never_panics(data in proptest::collection::vec(proptest::prelude::any::<u8>(), 0..512)) {
        let _ = is_http(&data);
        let _ = parse_http(&data);
        let _ = http_request_head_end(&data);
        let _ = http_request_authority(&data);
        let _ = is_http_redirect(&data, &data);
    }
}

#[test]
fn request_prefix_uses_supported_methods_and_preserves_other_protocols() {
    for prefix in [&b"G"[..], &b"GET /"[..], &b"\r\nPOST / HTTP/1.1"[..], &b"CO"[..]] {
        assert!(is_http_request_prefix(prefix));
    }
    for other in [&b"PING"[..], &b"EHLO host\r\n"[..], &b"get /"[..], &b"\x16\x03"[..]] {
        assert!(!is_http_request_prefix(other));
    }
}

#[test]
fn request_head_end_requires_complete_http1_headers_and_excludes_body() {
    for (head, body_start) in [
        (&b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n"[..], 37),
        (&b"POST / HTTP/1.0\nContent-Length: 5\n\n"[..], 35),
        (&b"TRACE / HTTP/1.1\r\n\r\n"[..], 20),
    ] {
        assert_eq!(head.len(), body_start);
        let mut request = head.to_vec();
        request.extend_from_slice(b"BODY\r\n\r\n");
        assert_eq!(http_request_head_end(&request), Some(body_start));
        for cut in 0..head.len() {
            assert_eq!(http_request_head_end(&head[..cut]), None, "cut {cut}");
        }
    }
    for invalid in [
        &b"PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n"[..],
        &b"GET / HTTP/2.0\r\nHost: example.com\r\n\r\n"[..],
        &b"GET / nonsense\r\nHost: example.com\r\n\r\n"[..],
        &b"GET / HTTP/1.1\rX\r\nHost: example.com\r\n\r\n"[..],
    ] {
        assert_eq!(http_request_head_end(invalid), None);
    }
}

#[test]
fn request_head_limit_excludes_body_and_rejects_oversized_heads() {
    let mut request = b"POST / HTTP/1.1\r\nContent-Length: 65536\r\n\r\n".to_vec();
    let body_start = request.len();
    request.extend(vec![0; HTTP_REQUEST_HEAD_LIMIT]);
    assert_eq!(http_request_head_end(&request), Some(body_start));

    let prefix = b"GET / HTTP/1.1\r\nX: ";
    for (head_len, expected) in [(65_535, Some(65_535)), (65_536, Some(65_536)), (65_537, None)] {
        let mut head = prefix.to_vec();
        head.extend(vec![b'a'; head_len - prefix.len() - 4]);
        head.extend(b"\r\n\r\n");
        assert_eq!(http_request_head_end(&head), expected, "head length {head_len}");
    }
}

#[test]
fn redirect_detection_compares_the_request_target_authority() {
    let request = b"GET http://real.example/path HTTP/1.1\r\nHost: decoy.example\r\n\r\n";
    let response = b"HTTP/1.1 302 Found\r\nLocation: https://cdn.real.example/next\r\n\r\n";
    assert!(!is_http_redirect(request, response));
}
