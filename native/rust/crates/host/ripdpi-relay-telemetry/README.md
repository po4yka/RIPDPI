# ripdpi-relay-telemetry

The host calls `install_quality_observer` to collect connection samples.
`serialize_runtime_telemetry` combines the session state, the host quality
window, and events for the selected runtime in a `NativeRuntimeSnapshot`.

Run `cargo test --locked -p ripdpi-relay-telemetry` in the app workspace to
check the snapshot and event fields.
