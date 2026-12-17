# h3 source patch

Upstream package: h3 0.0.9, MIT.
Upstream commit: e67c8802a56c3763a42ffdd888d30506580b4a24, directory h3.
Published crate SHA-256: `1f4e2c6a913fc1792a3f22d0e4b6f48378956aec17a6dc5a59b52c2e7138944e`.
Source: https://github.com/hyperium/h3/tree/e67c8802a56c3763a42ffdd888d30506580b4a24/h3

This copy preserves the published package and LICENSE. No package version changes. The local patch is 58 added and 9 removed lines in five files; `diff -ru` against the published crate shows all of it.

`ConnectionState::peer_settings` exposes the settings received from the peer and returns `None` before the peer's SETTINGS frame. The MASQUE client waits for it before it sends Extended CONNECT. SETTINGS decoding rejects a value above 1 for `ENABLE_CONNECT_PROTOCOL` and `H3_DATAGRAM` before the value is stored.

The receive path rejects connection-specific fields (`connection`, `keep-alive`, `proxy-connection`, `transfer-encoding`, `upgrade`, and `te` with a value other than `trailers`). A response must carry `:status` as its only pseudo-field and no `te` field. Trailers must carry no pseudo-field and no `te` field. A request must not carry `:status`. A malformed response stops the stream with H3_MESSAGE_ERROR in place of H3_REQUEST_CANCELLED.

HEADERS and PUSH_PROMISE payloads have a local 64 KiB limit, checked from the frame header. Upstream allows 1 MiB.

`recv_response` and `recv_trailers` carry cancel-safety documentation.

## 2026-12-17: rebase on 0.0.9 and removal blockers

Upstream 0.0.9 now contains these earlier local patches, and the fork no longer carries them: rejection of duplicate pseudo-fields and of pseudo-fields after regular fields, limits on SETTINGS and field-section frames, discard of unknown frame payloads, the protocol error for a frame that is incomplete at FIN, and the compiler-warning corrections.

The fork cannot be removed, because upstream 0.0.9 does not contain the patches listed above and a caller cannot apply them from outside the crate:

- `ConnectionState::settings` returns default values before the peer's SETTINGS frame arrives, so a caller cannot tell "not received" from "disabled". No other public API reports the received settings.
- The SETTINGS decoder stores `ENABLE_CONNECT_PROTOCOL` and `H3_DATAGRAM` values above 1, and `Settings` accessors then report them as enabled.
- Pseudo-fields are consumed inside `Header`. A caller sees only the `HeaderMap`, so it cannot detect a request pseudo-field in a response or a pseudo-field in trailers. The stream error code sent to the peer is also selected inside the crate.
- The field-section frame limit is a private constant.

Remove the fork when a published h3 release has all of the following: a public accessor that separates "peer SETTINGS not received" from the received values, rejection of non-boolean values for the two boolean settings, rejection of connection-specific fields and of pseudo-fields in the wrong message section for responses and trailers with H3_MESSAGE_ERROR, and a field-section frame limit of 64 KiB or a public setting for it. The acceptance check is that `ripdpi-masque` (`settings_tests`) and `ripdpi-diagnostics-http` (`http3/validation_tests.rs`, `http3/frame_limit_tests.rs`, `pmtu/resource_tests.rs`) pass against the registry crate with no assertion change. The connection-specific field check alone can move to the callers, because they receive the `HeaderMap`.
