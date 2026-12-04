# ripdpi-monitor-session

`ripdpi-monitor-session` builds the diagnostics `MonitorSession` of the host. `new_monitor_session` wires `ripdpi-monitor-engine` to the production candidate runtime launcher of `ripdpi-monitor-proxy-runtime` (with the Telegram WebSocket transport) and to a platform bridge over `ripdpi-native-log`: the passive events of a scan come from the `diagnostics` event ring, and a scan's log level is a scoped log level that clears itself on drop.

## Dependencies

- **Upstream:** `ripdpi-monitor-engine`, `ripdpi-monitor-proxy-runtime`, `ripdpi-ws-tunnel`, `ripdpi-diagnostics-contracts`, and `ripdpi-native-log`.
- **Downstream:** `ripdpi-android-diagnostics-adapter` (JNI marshalling and the session registry).

## Boundaries

- Scan logic stays in `ripdpi-monitor-engine`; event rings and log scopes stay in `ripdpi-native-log`.
- No `jni` dependency.

## Checks

Run focused checks with `cargo test -p ripdpi-monitor-session --locked`.
