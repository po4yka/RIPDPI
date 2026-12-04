# Change: Share the VPN tunnel with tethered clients in root mode

Task ID: `VPN-1796382217877379`

## Why

Devices connected to the phone's hotspot bypass RIPDPI. Android routes tethered traffic to the upstream network, and `VpnService` only captures traffic from local apps. The app has no code that changes this: the root helper has no routing commands, and the VPN session's local listener is private to the session. A user who shares a connection therefore gives the other devices an unprotected path, including DNS.

Android offers no way to route tethered traffic into a VPN without root, so this change is limited to root mode.

## What Changes

- Add an opt-in setting, off by default and available only with root mode, that routes traffic from tethered clients through the active VPN tunnel.
- Route the clients' DNS queries through the tunnel's DNS path.
- Keep tethered clients off the direct path while sharing is on: IPv6 is tunnelled or blocked, and an unexpected tunnel loss blocks client traffic until the VPN returns or the user disconnects.
- Restore the device's routing state on disconnect, when the setting or root mode is turned off, and after process death.
- Show whether sharing is active or failed. A sharing failure does not stop the VPN.

Behavior without root, and with the setting off, does not change.

## Capabilities

### New Capabilities

- `vpn-tether-sharing`: routing, DNS, fail-closed, cleanup, split-tunnel, status, and privacy behavior for tethered clients of an active VPN session.

### Modified Capabilities

None. `extended-root-runtime` keeps its requirements; the new capability relies on its access, lifecycle, and edition rules.

## Impact

- Root-helper wire protocol: new commands (`ripdpi-root-helper-protocol`, `ripdpi-root-helper`).
- Tunnel flow admission: `ripdpi-tunnel-core` UID policy.
- VPN service lifecycle in `:core:service` and the root-helper client in `:core:engine`.
- `AppSettings` protobuf, the settings backup codec, and the settings UI in `:app`.
- String resources in all 10 locales and the affected Roborazzi baselines.
- The Google Play package stays without this feature, as with other root code.
