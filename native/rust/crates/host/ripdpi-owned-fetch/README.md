# ripdpi-owned-fetch

`ripdpi-owned-fetch` runs the app-owned network fetches of the host: an HTTP request over the owned TLS stack (`execute`) and a native ECH handshake (`connect_ech`). Both take a JSON request and return a JSON response, and compose encrypted DNS resolution, platform socket protection, and TLS profiles.

## Dependencies

- **Upstream:** `ripdpi-dns-resolver`, `ripdpi-runtime-platform`, `ripdpi-tls-profiles`, `ripdpi-http1-framing`, `ripdpi-ffi-support`, and HTTP/TLS support crates.
- **Downstream:** `ripdpi-android-fetch-adapter` (JNI string marshalling) and `ripdpi-android` (ECH request handles).

## Boundaries

- DNS implementation stays in `ripdpi-dns-resolver`; TLS profile/ECH policy stays in `ripdpi-tls-profiles`; platform protection stays behind `ripdpi-runtime-platform`.
- No `jni` dependency.

## Design notes

- `HttpRequestId` and `EchRequestId` are non-owning identifiers for a cancellation reservation, carried as a signed 64-bit value.
- Reserve a request before exposing cancellation. A zero handle means that the
  active request limit was reached.
- Release a request only after execution returns, or when the reserved request
  never started.

## Checks

Run focused checks with `cargo test -p ripdpi-owned-fetch`.
