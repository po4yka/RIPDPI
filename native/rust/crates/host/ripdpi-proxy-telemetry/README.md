# ripdpi-proxy-telemetry

`ripdpi-proxy-telemetry` projects the proxy runtime's telemetry into the deterministic `NativeRuntimeSnapshot` that the host polls. `ProxyTelemetryObserver` is the `RuntimeTelemetrySink` of a proxy session; `ProxyTelemetryState` holds the session counters, the adaptive, autolearn, direct-path, and routing state, and drains the `proxy` event ring of `ripdpi-native-log`. `install_recorder` installs the process-wide runtime telemetry recorder once at library load.

## Boundaries

- Snapshot shape and serialization belong here. The payload is a golden-locked contract (`tests/golden/`, `NativeTelemetryGoldenTest.kt`); keep it deterministic.
- No raw device identifiers or packet payloads may be recorded.
- Pull model, about 1 Hz, never on a data path.
- No `jni` dependency. The JNI poll-telemetry exports live in `ripdpi-android-proxy-adapter`.

## Checks

Run focused checks with `cargo test -p ripdpi-proxy-telemetry`.
