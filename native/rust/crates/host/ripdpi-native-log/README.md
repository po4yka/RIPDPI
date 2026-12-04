# ripdpi-native-log

`ripdpi-native-log` is the native log and event pipeline for a host that embeds the native libraries: bounded per-subsystem event rings, the tracing layer that fills them, the tracing-to-`log` bridge, log scope levels, and the panic hook.

## Boundaries

- Event ring capacity, routing, drain, and the `NativeEventRecord` shape belong here.
- The platform log backend (Android logcat through `android_logger`) belongs in the host adapter, which passes it to `install_log_backend`.
- No `jni` dependency.

## Checks

Run focused checks with `cargo test -p ripdpi-native-log`.
