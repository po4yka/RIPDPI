# ripdpi-tunnel-session

`ripdpi-tunnel-session` owns the VPN tunnel sessions of the host: it parses the tunnel config payload, keeps the session handle registry, adopts the TUN fd, runs the `ripdpi-tunnel-core` worker through its start/stop/destroy lifecycle, and reports stats, telemetry, forwarding evidence, and PCAP capture sets.

## Dependencies

- **Upstream:** `ripdpi-tunnel-core`, `ripdpi-tunnel-config`, `ripdpi-runtime-platform`, `ripdpi-pcap`, `ripdpi-quality`, `ripdpi-telemetry`, `ripdpi-native-log`, and `ripdpi-ffi-support`.
- **Downstream:** `ripdpi-tunnel-android` (JNI marshalling).

## Boundaries

- No `jni` dependency. A failure returns `SessionError`; its variant selects the Java exception class, and its message is the exception message (`tunnel_exception_messages.json`).
- `TunnelSessionId` is a non-owning signed 64-bit identifier. `0` and negative values are invalid, and the id of a destroyed session fails lookup.
- The TUN packet pump stays in `ripdpi-tunnel-core`; capture file encoding stays in `ripdpi-pcap`.

## Checks

Run focused checks with `cargo test -p ripdpi-tunnel-session --locked`. The loom models run with `--features loom -- loom`.
