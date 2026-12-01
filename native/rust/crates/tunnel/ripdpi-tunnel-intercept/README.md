# ripdpi-tunnel-intercept

`ripdpi-tunnel-intercept` applies TUN-egress interception and strategy execution over packets flowing through the tunnel runtime.

## Dependencies

- **Upstream:** `ripdpi-packets`, `ripdpi-protocol-detect`, `ripdpi-runtime-platform`, `ripdpi-strategy-config`, `ripdpi-strategy-ipv6`, `ripdpi-strategy-registry`, `ripdpi-strategy-trait`, `ripdpi-strategy-udp`.
- **Downstream:** `ripdpi-tunnel-core`.

## Boundaries

- Packet interception and strategy dispatch belong here.
- TUN device I/O belongs in `ripdpi-tun-driver` / `ripdpi-tunnel-core`; individual strategy implementations stay in `ripdpi-strategy-*` crates.

UDP rules use the existing payload classifier for QUIC, DTLS, STUN, DHT, DNS, and
WireGuard. A protocol filter does not match unrelated UDP packets. Use an empty
filter or `proto: [any]` to accept all protocols. Port and hostname filters still
apply. TUN Lua receives the detected protocol and payload subtype; QUIC retains
its parsed version and hostname markers. Detection uses existing signature
heuristics, not complete protocol validation.

For TCP, `dns` requires a length prefix and a plausible DNS header in the
current segment. An empty TCP SYN or ACK cannot match `dns`. The TCP selectors
`tls`, `http` and `mtproto` match any TCP packet, so packet-level strategies see
SYN and ACK packets. TUN Lua still gets the payload class (including TLS without
SNI) from the shared detector, and the known transport (`dis.udp` or `dis.tcp`).

## Checks

Run focused checks with `cargo test --locked -p ripdpi-tunnel-intercept`.
