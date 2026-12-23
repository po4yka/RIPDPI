# ADR 0028: host, android, and helpers code decisions

> Status: Accepted. Decision date: 2026-12-05.

## Context

Wave 3 of epic `EPC-1796024149053262` (task `RST-1796407543326815`) fixed the semantic-gate findings in the `host`, `android`, and `helpers` crate groups. The fixes moved code into new files. A comment that has no rename source cannot move with its code under the comment ratchet, so this file keeps the decisions those comments held.

## Decisions

### ripdpi-proxy-telemetry: `ProxyTelemetryState` is the proxy telemetry sink

`ProxyTelemetryState` implements `RuntimeTelemetrySink` in `src/state/sink.rs`. The `state` module owns the counters and strings. At startup the Android adapter calls `enable_process_quality_window` on the session state. The two upstream connect callbacks update both session statistics and the process window. A connection without a measured RTT adds no latency sample. `record_client_error` records an error that the adapter has only as text. It does not count a network error because no errno is known.

- `on_listener_started` pushes readiness to the installed observer (ADR 0003) at the point where the `runtime_ready` event is emitted, so the Kotlin wrapper does not poll. Without an observer it is a no-op.
- A classified failure counts toward the DNS, TLS, or connection warning of its family. `CapabilitySkipped` and `Unknown` count toward none: a skipped candidate did not fail, and an unknown class says nothing about the connection. `is_internet_target` (ADR 0026) now lives in the same file.
- The multi-line `// Ordering:` comments of the moved event methods became one line each and keep their happens-before edge.

### ripdpi-tunnel-android: one leaf body module per Kotlin binding class

`src/entry.rs` keeps every `Java_*` export. The bodies it calls live in `src/session.rs` (`Tun2SocksNativeBindings` and `TunForwardingEvidenceNativeBindings`) and `src/pcap.rs` (`PcapBridge`); `src/session_result.rs` maps a `SessionError` to its Java exception and holds the outcome handling that every session entry shares (same log text, exception, and fallback as before), because the native-contracts gate keeps `session.rs` to `*_entry` bodies. The former `session` module only re-exported the bodies of its two children. As in the relay, warp, and AmneziaWG crates, the facade calls bodies in leaf modules grouped by concern, and no module only re-exports bodies; `docs/architecture/JNI_CONTRACT.md` states it. No `Java_*` symbol, descriptor, or Kotlin name changed.

### ripdpi-root-helper: `dispatch` owns command routing and descriptor ownership

`handle_connection` hands the received descriptor to `dispatch` as an `OwnedFd` and gets the reply descriptor back as an `OwnedFd`. `dispatch` routes each command and turns the descriptor into a `TcpStream` or `UdpSocket` with the safe `From<OwnedFd>`; the command bodies in `dispatch/*` take that socket. No received descriptor crosses a function boundary as a raw integer, so the former `unsafe` adoptions (`OwnedFd::from_raw_fd` in dispatch and in `main`, `adopt_tcp_stream`, `adopt_udp_socket`) and `close_received_fd` are gone.

- A rejected request, a parameter decode failure, and a handler error drop the descriptor, which closes it once. Before the RAII fix a decode failure leaked one uid-0 socket per malformed request; `decode_params_failure_closes_inbound_stream_fd` pins this.
- `handle_connection` never closes the received descriptor itself: dispatch owns it (audit F17). The ownership is now in the types.
- A handler that returns the socket returns the received descriptor; the client side swaps it into its own stream with `dup3`. Nothing in the helper replaces the descriptor, so the former seqovl note about an internal `dup2` was dropped.
- The IPC wire format and the descriptor that each command returns did not change.
