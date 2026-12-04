# ripdpi-http1-framing

**Layer:** L1 -- protocol / core.

`ripdpi-http1-framing` wraps the connection IO of a hyper HTTP/1 client and rejects a response head that has both `Content-Length` and `Transfer-Encoding` (RFC 9112 section 6.3). hyper 1.13 drops `Content-Length` from such a response, so a check on the parsed headers cannot see the conflict.

## Dependencies

- **Upstream:** `hyper`, `httparse`.
- **Downstream:** the HTTP/1 clients that read responses from untrusted servers: `ripdpi-dns-resolver` (manual DoH), `ripdpi-apps-script-core` (domain fronter), `ripdpi-owned-fetch`. `authority_header_value` (the `Host` header value without a default port) serves `ripdpi-owned-fetch` and `ripdpi-warp-android`.

## Boundaries

- Raw response-head framing checks belong here. Status, media type, and body limits stay with each client.
- The guard checks every head up to the first final (non-1xx) head, then passes the body through. Each write re-arms it, because hyper writes a new request only after it has read the previous response body.
- A head that `httparse` rejects passes through unchanged: hyper parses it with the same parser and rejects it. This needs hyper's default parser options, so do not enable `allow_spaces_after_header_name_in_responses`, `allow_obsolete_multiline_headers_in_responses`, or `ignore_invalid_headers_in_responses` on a guarded client. The same rule lets the body of an early error response, read while the request body is still being written, pass through.
- A head larger than 1 MiB is rejected.
- Residual: when a hostile server answers early and ends that body with a valid partial head, the bytes stay in the buffer. The next head on the reused connection then fails `httparse` and passes through unchecked. Only the apps-script fronter reuses connections.
- A connection upgrade (101) is not supported: the first write after it re-arms the check on tunnel bytes.
- A reqwest client cannot use this guard: reqwest does not expose its connection IO. The reqwest DoH path in `ripdpi-dns-resolver` accepts such a response and decodes it as chunked (Transfer-Encoding overrides Content-Length, RFC 9112 section 6.3).

## Checks

Run focused checks with `cargo test -p ripdpi-http1-framing`.
