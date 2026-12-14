---
id: VPN-1796382217877379
title: Share the VPN tunnel with tethered clients in root mode
area: vpn
priority: medium
---

## Goal

Let a rooted device route traffic from its tethering clients through the active VPN tunnel, with no direct path for those clients while sharing is on.

## Acceptance criteria

- A rooted-device spike confirms the routing approach, or the task is dropped with the recorded reason.
- With sharing on, a hotspot client's TCP, UDP, and DNS traffic uses the tunnel; IPv6 and tunnel loss do not open a direct path.
- Disconnect, turning the setting or root mode off, and process death restore the device's routing state.
- Per-app routing still blocks local apps; the default and non-root behavior is unchanged.
- The requirements in `openspec/changes/root-tether-vpn-sharing` (at revision `7d9364421d`) pass on a physical rooted device.

## Remaining steps

- [ ] Confirm on a rooted device that manual rules route a hotspot client through the tunnel and record rule priorities, offload behavior, and the tethering change signal
- [ ] Add root-helper commands that enable, disable, and report tether sharing with owned rules, fail-closed drop, DNS redirect, IPv6 block, and stale recovery, with protocol and handler tests
- [ ] Admit unattributed tunnel flows only from tethering prefixes excluding device addresses, with UID policy tests
- [ ] Drive sharing from the VPN session lifecycle with reconcile on tethering, tunnel, setting, and root changes and isolated failure state, with service tests
- [ ] Add the sharing setting, backup codec field, settings toggle, and status in all locales, with UI and locale gates
- [ ] Run the physical rooted-device acceptance for every requirement and record evidence

## Spec changes on completion

Apply these to `docs/specs/` in the commit that finishes the task.

### `docs/specs/vpn-tether-sharing.md`

##### Purpose

Let a rooted device route traffic from its hotspot, USB, and Bluetooth tethering clients through the active RIPDPI VPN tunnel, without giving those clients a direct path and without changing behavior for devices that do not use the feature.

##### ADDED Requirements

###### Requirement: REQ-TETHER-OPT-IN — Explicit root-only opt-in

Tunnel sharing MUST be off by default. The app MUST offer the setting only in builds that include root code and only while root mode is enabled. The app MUST NOT change device routing for tethered clients while the setting is off. The setting MUST survive settings export and import.

####### Scenario: Default installation

- **WHEN** a user connects the VPN and turns on the hotspot without changing settings
- **THEN** the app issues no privileged routing operation and tethered clients use the upstream network as before

####### Scenario: Root mode is off

- **WHEN** root mode is disabled or the build excludes root code
- **THEN** the sharing setting is not offered and a stored value has no effect

###### Requirement: REQ-TETHER-ROUTE — Tethered traffic uses the tunnel

While sharing is on, the VPN is connected, and tethering is active, the service MUST route IPv4 TCP and UDP traffic from tethered clients through the VPN tunnel under the session's active strategy. The service MUST apply this to tethering that starts or changes interface during the session and after each tunnel re-establishment.

####### Scenario: Hotspot client opens a connection

- **WHEN** a client of the device's hotspot opens a TCP connection to an internet host with sharing on
- **THEN** the connection is carried by the VPN tunnel and reaches the host

####### Scenario: Hotspot starts after the VPN

- **WHEN** the user turns on the hotspot during a connected session with sharing on
- **THEN** new clients are routed through the tunnel without a reconnect

###### Requirement: REQ-TETHER-DNS — Client DNS uses the tunnel

While sharing is active, DNS queries from tethered clients MUST be resolved through the tunnel's DNS path and MUST NOT be sent by the device's tethering resolver to the upstream network.

####### Scenario: Client resolves a name

- **WHEN** a tethered client sends a DNS query to the address it received from the device
- **THEN** the query is answered through the tunnel's DNS path and no query for that name leaves on the upstream network outside the tunnel

###### Requirement: REQ-TETHER-NO-DIRECT — No direct path while sharing is on

While sharing is on, traffic from tethered clients MUST NOT leave on the upstream network outside the tunnel. IPv6 from tethered clients MUST be tunnelled or blocked. When the tunnel is lost without a user disconnect, the service MUST block tethered client traffic until the tunnel returns or the user disconnects.

####### Scenario: Client has an IPv6 address

- **WHEN** a tethered client sends IPv6 traffic and the session cannot carry it
- **THEN** the traffic is blocked and does not use the upstream network

####### Scenario: Tunnel fails during sharing

- **WHEN** the tunnel stops unexpectedly with sharing active
- **THEN** tethered clients have no internet access until the tunnel is re-established or the user disconnects

###### Requirement: REQ-TETHER-CLEANUP — Device routing is restored

The service MUST remove every routing, filtering, and DNS change it made when the user disconnects, turns sharing off, or disables root mode. After the app process dies with sharing active, the app MUST remove leftover changes before the next session starts and when root access is next used. Cleanup MUST be safe to repeat and MUST NOT remove rules the app did not create.

####### Scenario: User disconnects

- **WHEN** the user disconnects the VPN with sharing active
- **THEN** the device's routing and firewall state for tethering equals its state before sharing started, and clients use the upstream network

####### Scenario: Process is killed

- **WHEN** the app process is killed with sharing active and the app starts again
- **THEN** the leftover changes are removed before a new session installs its own

####### Scenario: Cleanup cannot finish

- **WHEN** a cleanup operation fails
- **THEN** the app reports the failure to the user and retries on the next root operation

###### Requirement: REQ-TETHER-SPLIT-TUNNEL — Local app routing stays enforced

Admitting tethered flows MUST NOT weaken per-app routing. The tunnel MUST continue to block a flow from a local app that per-app routing excludes, including a flow sent from an address that belongs to the device on a tethering interface.

####### Scenario: Excluded app binds to the tunnel

- **WHEN** an app excluded from the VPN sends a flow into the tunnel interface from the device's tethering gateway address
- **THEN** the tunnel blocks the flow

####### Scenario: Tethered client flow

- **WHEN** a flow arrives from a tethered client's address with sharing active
- **THEN** the tunnel admits it although it has no owning app

###### Requirement: REQ-TETHER-STATUS — Sharing state is visible and isolated

The app MUST show whether sharing is active or has failed. A failure to start or keep sharing MUST NOT stop the VPN session for local apps, and MUST leave tethered clients without a direct path only as REQ-TETHER-NO-DIRECT requires.

####### Scenario: Device rejects the routing change

- **WHEN** a privileged routing operation fails at session start
- **THEN** the VPN connects for local apps, the app shows that sharing failed, and no partial change remains

###### Requirement: REQ-TETHER-PRIVACY — No client identifiers leave memory

The app MUST NOT write tethered clients' IP or hardware addresses, the tethering network's addresses, or interface identifiers to logs, telemetry, diagnostics exports, or persistent storage.

####### Scenario: Diagnostics export after sharing

- **WHEN** the user exports diagnostics after a session with sharing active
- **THEN** the export contains the sharing state and failure category and no client or tethering network address
