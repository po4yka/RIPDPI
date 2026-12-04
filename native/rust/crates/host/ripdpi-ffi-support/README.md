# ripdpi-ffi-support

`ripdpi-ffi-support` holds the primitives every foreign-language entry point needs: `ffi_boundary` (panic containment that returns a sentinel instead of unwinding into foreign code) and `HandleRegistry` (opaque non-zero `u64` handles that fit a Java `long`).

## Boundaries

- Entry points call `ffi_boundary`; the JNI exports in the `android` crates stay the only callers that cross a foreign ABI.
- Handle values follow `contract-fixtures/handle_contract.json`: `0` is invalid, the first valid handle is `1`.
- No `jni` dependency.

## Checks

Run focused checks with `cargo test -p ripdpi-ffi-support`, and the loom model with `cargo test -p ripdpi-ffi-support --features loom -- loom`.
