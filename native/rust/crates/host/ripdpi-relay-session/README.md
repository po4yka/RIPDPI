# ripdpi-relay-session

`ripdpi-relay-session` turns a relay config JSON into a relay session of the host and reports its telemetry. `create_session` checks the config schema version and selects the standard relay runtime of `ripdpi-relay-core` or the Google Apps Script runtime of `ripdpi-apps-script-core`. `serialize_runtime_telemetry` builds the relay `NativeRuntimeSnapshot`: the runtime telemetry, the `relay` event ring of `ripdpi-native-log`, and the process-wide connection-quality window that `install_quality_observer` feeds.

## Dependencies

- **Upstream:** `ripdpi-relay-core`, `ripdpi-apps-script-core`, `ripdpi-quality`, and `ripdpi-native-log`.
- **Downstream:** `ripdpi-relay-android` (JNI marshalling and the session registry).

## Boundaries

- No `jni` dependency.
- The snapshot payload is a contract (`relay_snapshot_fields.json`, `relay_event_fields.json`, `docs/architecture/TELEMETRY_CONTRACT.md`); keep it deterministic.

## Checks

Run focused checks with `cargo test -p ripdpi-relay-session --locked`.
