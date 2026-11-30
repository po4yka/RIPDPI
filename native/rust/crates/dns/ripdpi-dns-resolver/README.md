# ripdpi-dns-resolver

`ripdpi-dns-resolver` owns RIPDPI's native encrypted DNS client paths. Current implemented modes are DoH, DoT, DNSCrypt, DoQ, and ODoH client mode.

## ODoH Client Mode Constraints

ODoH support is client-only and follows RFC 9230: the client encrypts DNS wire queries to an Oblivious Target with HPKE, sends the encrypted ODoH message through an Oblivious Proxy over HTTPS, and decrypts the target response returned through that proxy.

ODoH is resolver privacy, not DPI evasion. It prevents any one non-colluding server from seeing both the client IP address and the DNS query contents; it does not make DNS traffic look less like HTTPS to a censor than the client-to-proxy HTTPS leg already does.

Non-goals are an ODoH server or target role, hand-rolled HPKE, crypto agility beyond RFC 9230's default suite, and any fallback that presents ODoH as a DPI-bypass transport.

The proxy and target must be non-colluding. A same-operator proxy and target pair gives no privacy benefit over plain DoH because one operator can observe both client IP and query contents, so ODoH endpoint configuration requires explicit proxy and target operator IDs and refuses blank or matching operator IDs before any network request is sent.

## Design notes

`resolver/doq/mod.rs` owns the DoQ endpoint state and its construction:

- `DoqState` holds a DoQ endpoint and its cached connection. quinn spawns the endpoint and connection drivers on the runtime that built them, so they work only while that runtime runs. `connect_failed_at` records when the last connect over every bootstrap IP failed; queries inside the backoff window fail fast instead of each one running the whole connect loop again.
- `build_doq_endpoint_for_endpoint` must run inside a Tokio runtime: quinn registers the socket and spawns the endpoint driver on it.
- RFC 9250 section 5.4: DoQ queries carry no EDNS(0) padding, so the endpoint pads at the QUIC level to hide the length of the queried name.
- RFC 9250 section 4.3.3: a DoQ server must not open streams, and one response is at most a 2-byte length plus 65,535 bytes (`DOQ_STREAM_RECEIVE_WINDOW`). The endpoint allows zero peer streams and sets the stream and connection receive windows from that size. The quinn defaults (100 + 100 peer streams, 1.25 MB for each stream, no connection limit) would let a server keep hundreds of megabytes in this process.
