# routing-rule-validation Specification

## Purpose

The native engine routes by destination and, in VPN mode, by app. A rule can send traffic to a specific server. One enabled rule that it cannot apply makes the whole policy unavailable, and the connection does not start. The app finds such a rule before the start.

## Requirements

### Requirement: REQ-RULE-SAVE — Refuse a rule that cannot be applied

The rule editor MUST use `DestinationRoutingPolicyCompiler` to check an enabled rule before it saves the rule. When the compiler rejects the rule, the editor MUST keep the stored rule unchanged and show the reason. A disabled rule can be saved.

#### Scenario: Wrong entry

- **WHEN** the user saves an enabled rule with a port, CIDR, or domain entry that is not valid
- **THEN** the rule is not saved
- **AND** the editor names the field and the line

### Requirement: REQ-RULE-UNSUPPORTED — Do not offer unsupported choices

The editor MUST NOT offer source ports, process names, or a server group in a rule that does not contain them. Below Android 10, the editor MUST NOT offer apps in such a rule. When a stored rule contains one, the editor MUST show it so that the user can clear it.

#### Scenario: Stored rule with an app below Android 10

- **GIVEN** an enabled rule with an app, from an earlier version or a backup
- **WHEN** the user opens the rule
- **THEN** the editor shows the app selection and the reason
- **AND** the user can clear the app even when it is not installed
- **AND** the user can save the rule after the selection is empty

### Requirement: REQ-RULE-APPS — Apply a rule to selected apps

In VPN mode, a rule with apps MUST match only connections that one of these apps opened. The other matchers of the rule MUST also match. Apps that share one Android UID count as one app. The app MUST send opaque app tags to native code, not package names. The proxy does not apply app rules to a client that is not the VPN tunnel.

#### Scenario: Block one app

- **WHEN** the VPN runs with an enabled rule that blocks an app
- **THEN** connections of that app are blocked
- **AND** connections of other apps continue

#### Scenario: Unknown owner

- **WHEN** Android does not identify the owner of a VPN connection in 1 second and the other matchers of an app rule match
- **THEN** a block rule blocks the connection
- **AND** a direct rule keeps it in the tunnel
- **AND** a later block rule still applies

#### Scenario: DNS query for a domain in an app rule

- **WHEN** a direct rule contains apps and a domain
- **THEN** the DNS query for the domain stays in the tunnel, because the query has no app identity

#### Scenario: Custom packet strategy

- **WHEN** a custom strategy sends a packet itself, before the connection reaches the proxy
- **THEN** routing rules do not apply to that packet

### Requirement: REQ-RULE-SERVER — Send traffic of a rule to its server

The editor MUST offer the servers that the built-in relay engine runs. It MUST NOT offer NaiveProxy, Tor, Google Apps Script, Snowflake, WebTunnel, obfs4, or a published Cloudflare tunnel. Traffic that matches a rule with a server MUST use that server or be blocked. It MUST NOT use a different route. Enabled rules can use a maximum of 8 servers.

#### Scenario: Server for one domain

- **WHEN** an enabled rule sends a domain to a server that is not the main server
- **THEN** connections to the domain use that server
- **AND** other connections use the main route

#### Scenario: Server is not available

- **WHEN** the server of a rule was deleted, did not start, or does not respond
- **THEN** traffic of the rule is blocked
- **AND** the session and other rules continue

#### Scenario: Server without UDP

- **WHEN** a rule for UDP uses a server that does not relay UDP
- **THEN** the UDP traffic of the rule is blocked

#### Scenario: Uncertain match

- **WHEN** Android does not identify the app of a connection, or the engine cannot decide if the rule matches
- **THEN** a rule with a server blocks the connection

#### Scenario: Host appears after the first packets

- **WHEN** a rule matches a domain, and the first datagram of a QUIC connection contains only a part of the server name
- **THEN** the proxy holds the datagram until the name is complete
- **AND** a rebuilt UDP flow or a repeated TCP connect keeps the server of the rule

#### Scenario: Protocol without a client-side name

- **WHEN** a transparent TCP connection contains no server name before the server sends data
- **THEN** a rule for a domain does not match the connection
- **AND** a rule for an app, an address, or a port matches it

#### Scenario: QUIC packets without a name

- **WHEN** a UDP port was idle, and its QUIC connection continues after the UDP association closed
- **THEN** a rule for a domain does not match, because the packets contain no name
- **AND** a rule for an app, an address, or a port matches the packets

#### Scenario: Server instance stops

- **WHEN** the local relay instance of a rule server stops during a session
- **THEN** the service takes its port and closes each connection to it
- **AND** the session fails if a different app already has the port. If the user blocks traffic on engine failure, traffic stays blocked

#### Scenario: Local network permission

- **WHEN** the user revokes the local network permission, and a rule server is on the local network
- **THEN** the session stops

#### Scenario: DNS server of AmneziaWG

- **WHEN** AmneziaWG is the main route, and a rule with a server matches a DNS query to a DNS server of the tunnel
- **THEN** the query uses the tunnel

#### Scenario: Deleted server in the editor

- **WHEN** the user opens a rule whose server was deleted
- **THEN** the editor shows that the server was deleted
- **AND** the user can select a different outbound

### Requirement: REQ-RULE-LIST — Mark the rule that blocks the start

The rule list MUST mark each enabled rule that the compiler rejects by itself. It MUST also show a warning when the stored domain bypass list blocks the start. Before the editor saves or enables a rule, the app MUST check the resulting active policy, including the managed bypass rule, in the same transaction as the write. A user can always disable a rule.

#### Scenario: Server limit

- **WHEN** a save or a switch would activate a ninth server
- **THEN** the app shows the error and keeps the previous rules

#### Scenario: Switch after a reorder

- **WHEN** the user switches a rule before the list shows its new position
- **THEN** the switch changes only the enabled state and keeps the new order

### Requirement: REQ-DOMAIN-SYNTAX — Use one domain syntax

The domain bypass list MUST NOT save an entry or a number of entries that the compiler rejects. Both MUST reject `domain_regex:`, wildcards, and underscores.

#### Scenario: Regular expression in the bypass list

- **WHEN** a bypass draft contains a `domain_regex:` line and a valid domain
- **THEN** the valid domain is saved
- **AND** the editor shows an error for the `domain_regex:` line
