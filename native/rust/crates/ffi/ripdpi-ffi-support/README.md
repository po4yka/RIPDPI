# ripdpi-ffi-support

`ripdpi-ffi-support` holds the primitives every foreign-language entry point needs: `ffi_boundary` (panic containment that returns a sentinel instead of unwinding into foreign code), `HandleRegistry` (opaque non-zero `u64` handles that fit a Java `long`), and `NativeBridgeError` (the typed error payload that `decorate_message` appends to an exception message after `NATIVE_BRIDGE_ERROR_SENTINEL`).

## Boundaries

- JNI functions in `android` and C entry points in `apple` call `ffi_boundary` to contain panics.
- The `NativeBridgeError` JSON shape and sentinel are a wire contract with `NativeBridgeErrorPayload.kt`; additive fields keep `NATIVE_BRIDGE_ERROR_SCHEMA_VERSION`.
- Handle values follow `external/android-libraries/contract-fixtures/handle_contract.json`: `0` is invalid, the first valid handle is `1`.
- No `jni` dependency.

## Checks

Run focused checks with `cargo test -p ripdpi-ffi-support`, and the loom model with `cargo test -p ripdpi-ffi-support --features loom -- loom`.
