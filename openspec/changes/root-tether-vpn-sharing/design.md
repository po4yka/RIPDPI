## Context

See `proposal.md` for motivation. Current state, from code:

- The tunnel address is `10.10.10.10/32` and `fd00::1/128` with default routes (`VpnTunnelRoutePlan.kt`). Nothing forwards other hosts into it.
- `ripdpi-tunnel-core` enables smoltcp `any_ip`, so the tunnel already accepts packets from any source address and answers them.
- On API 31+ the tunnel's UID policy blocks a flow whose owning app cannot be resolved (`uid_policy.rs`, `block_unresolved`). A forwarded packet has no owning app.
- The root helper speaks a `v4/...` command set of 18 commands: packet injection, nfqws2, capability probe, shutdown. None changes routing. `nfqws2/stale.rs` already recovers leftover firewall state after process death.
- The Play package excludes root code (`extended-root-runtime`, REQ-ROOT-EDITION).

Not known from code and decided by the first execution step on a rooted device: the priority of the platform's tethering rule and the tunnel's routing table on current Android versions, whether tethering offload bypasses the firewall, and which signal reports tethering interface changes to an ordinary app.

## Goals / Non-Goals

- Goal: transparent IPv4 TCP/UDP and DNS for tethered clients through the active tunnel, in root mode.
- Goal: no direct path for those clients while sharing is on; exact restoration of device state afterwards.
- Non-goal: any sharing without root. Android has no API for it.
- Non-goal: a LAN proxy listener in VPN mode. It stays private to the session.
- Non-goal: tunnelling client IPv6 in the first version. It is blocked; tunnelling can follow if the spike shows the tunnel carries forwarded IPv6.
- Non-goal: per-client policy, traffic accounting, or a client list.

## Decisions

- **Routing, not NAT.** The helper adds policy rules that send packets arriving on a tethering interface to the tunnel's routing table, plus forward-accept rules for the tethering/tunnel pair. `any_ip` makes source NAT unnecessary. Rejected: MASQUERADE on the tunnel, which adds conntrack state and hides the client address the UID gate needs.
- **The helper owns the rules.** All changes live in chains and rule priorities named and owned by RIPDPI, so cleanup deletes by owner and repeats safely. Requests carry intent (enable for this tunnel, disable, status); the helper derives interface names and table numbers from kernel state. Rejected: Kotlin passing shell fragments or rule text, which widens the privileged surface.
- **Fail-closed is a rule, not a process.** A lower-priority owned rule drops forwarded tethering traffic that does not reach the tunnel table. It holds when the tunnel interface disappears and when the app process is dead. A user disconnect removes it.
- **DNS by redirect.** Port 53 from tethering interfaces is redirected to the tunnel's DNS address. Rejected: changing the DHCP-advertised resolver, which the platform owns.
- **IPv6 is dropped** on tethering interfaces while sharing is on.
- **UID gate exemption by source prefix.** The service gives the tunnel the active tethering prefixes. A flow with no owning app is admitted only when its source is inside such a prefix and is not an address of the device itself. Everything else keeps `block_unresolved`.
- **Sharing failure is isolated.** The service treats sharing as an add-on to a connected session: start after the tunnel is established, report failure as state, never fail the session.
- **Stale recovery reuses the nfqws2 pattern**: delete owned chains and rules at helper start and before enabling.
- **Wire version.** Whether new commands fit `v4` or need a version step follows the protocol crate's existing rule; the second execution step reads it from `ripdpi-root-helper-protocol` and its tests before adding commands.

## Contracts and ownership

- Rust: `platform/ripdpi-root-helper-protocol` (commands, params, limits), `helpers/ripdpi-root-helper` (handlers, stale recovery), `tunnel/ripdpi-tunnel-core` (`uid_policy.rs` and its admission seams), the JNI adapter that arms the UID policy.
- Kotlin: `:core:engine` root-helper client; `:core:service` VPN session lifecycle and root reconciliation; `:core:data` settings model, proto, and backup codec; `:app` settings UI and status.
- Serialized shared files, one writer each: `app_settings.proto` (new field number chosen with the `protobuf-schema-evolution` skill), root-helper `wire.rs`/`commands.rs`, all 10 locale resource sets plus `config/i18n/translatable-keys.txt`, Roborazzi baselines (approval under `golden-bless-discipline.md`), `Cargo.lock` only if a dependency is added (none planned).
- New non-loopback sockets are not created, so the `VpnService.protect()` invariant is not involved.

## Risks / Trade-offs

- Tethering offload (hardware or BPF) may forward established flows past the firewall → the spike measures it; if it bypasses the rules, the helper disables offload for the session or the feature is reported unsupported on that device.
- Rule priorities and interface names differ between Android versions and vendors → the helper reads live kernel state; unknown layouts fail with a typed error and leave no change.
- Leftover drop rule after a crash leaves clients offline → stale recovery at app start and helper start; the status row states the cause.
- The exemption widens the UID gate → limited to tethering prefixes minus device addresses, covered by tests on the pure policy.
- Rooted-device coverage in CI is absent → acceptance is a physical-device run under `test-lab/acceptance/README.md`, reported separately.

## Migration Plan

The new setting defaults to off, so existing installations see no change and no data migration is needed. Old backups import with sharing off. Rollback: turn the setting off, which removes all owned rules; reverting the code leaves at most stale owned rules, which the previous step's recovery or a reboot clears. Rollout gates: the spike result, then `cargo test --locked` for the three crates, `:core:service:testDebugUnitTest`, `:app:testGithubDebugUnitTest`, both locale lint tasks, `./gradlew staticAnalysis`, `just ci-gates`, and the physical-device acceptance run.
