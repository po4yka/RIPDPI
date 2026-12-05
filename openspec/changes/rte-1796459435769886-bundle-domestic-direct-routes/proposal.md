# Change: Apply domestic destination route rules from the bundle payload

Task ID: `RTE-1796459435769886`

## Why

The server bundle will carry destination route rules that send domestic destinations direct (`po4yka/ripdpi-vpn-deploy#SCR-1796189050566292`). Domestic platforms then see the device's own address in ordinary requests, and the server's egress address burns less often. RIPDPI parses only `package_name` entries from `route.rules`, so it would drop these rules and keep sending every destination through the tunnel.

## What Changes

- The bundle route parser maps the domestic destination rules (domain suffixes, IP ranges, or the pinned rule set the server emits) to `DestinationRoutingRule` entries with the direct action; golden tests cover present, absent and malformed rules.
- The bundle rule applies after user bypass rules and per-app rules and before the default tunnel action; names that match it resolve outside the tunnel.
- The user can turn off bundle-provided destination rules for a profile; user-defined rules keep precedence in every case.
- The drift pin matches the vendored bundle contract that describes the new rules.
- A device test with a staging bundle shows a matching destination reached from the device address and another destination reached through the tunnel.

## Capabilities

### New Capabilities

- `rte-1796459435769886-bundle-domestic-direct-routes`: apply bundle-provided domestic destination route rules.

### Modified Capabilities

- None.

## Impact

- `core/data/runtime-state` subscription parsing, `core/engine-api` destination routing policy, profile settings, and the vendored bundle contract fixtures (single writer).
- Out of scope: hiding VPN presence from applications; UID admission (`VPN-1786264762917166`) owns tunnel-binding applications.
