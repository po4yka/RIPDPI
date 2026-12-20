# android-support

`android-support` contains the JNI primitives shared by the Android-facing native crates: Java exception helpers, the shared `JavaVM`, `JNI_VERSION`, and the `JNI_OnLoad` sequence (`on_load`: `SIGPIPE` disposition, the Android logcat backend for `ripdpi-native-log`, and the panic hook).

## Boundaries

- Used only by Android/JNI adapter crates and artifact roots.
- Must not be pulled into JNI-free runtime, relay, diagnostics, strategy, or protocol crates.
- The `ffi` group supplies panic boundaries and handles through `ripdpi-ffi-support`. The `host` group supplies event rings, tracing and log levels through `ripdpi-native-log`.

## Checks

Run focused checks with `cargo test -p android-support`.
