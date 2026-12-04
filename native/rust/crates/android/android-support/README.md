# android-support

`android-support` contains the JNI primitives shared by the Android-facing native crates: Java exception helpers, the shared `JavaVM`, `JNI_VERSION`, and the `JNI_OnLoad` sequence (`on_load`: `SIGPIPE` disposition, the Android logcat backend for `ripdpi-native-log`, and the panic hook).

## Boundaries

- Used only by Android/JNI adapter crates and artifact roots.
- Must not be pulled into JNI-free runtime, relay, diagnostics, strategy, or protocol crates.
- Host-neutral primitives live in `host`: `ripdpi-ffi-support` (panic boundary, handle registry) and `ripdpi-native-log` (event rings, tracing layer, log levels).

## Checks

Run focused checks with `cargo test -p android-support`.
