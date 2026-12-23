# relay-mode-editor-kinds Specification

## Purpose

Mode Editor lets users configure every supported relay kind and safely update imported profiles without losing parameters or credentials.

## Requirements

### Requirement: REQ-RLY-1790340340749310-001 — Complete kind forms

The Mode Editor MUST expose editable fields needed for VLESS TLS/xHTTP, Trojan, Shadowsocks, Google Apps Script, Mieru, and SSH profiles.

#### Scenario: Create a supported relay profile

- **WHEN** a user selects one of the six kinds and enters valid connection settings
- **THEN** the editor saves a profile and credentials usable by the existing relay runtime

### Requirement: REQ-RLY-1790340340749310-002 — Lossless profile update

The Mode Editor MUST load and preserve every imported profile field and credential during an edit unless the user changes that field.

#### Scenario: Update an imported profile

- **WHEN** a user changes one field of an imported profile and saves
- **THEN** its other configuration and credentials remain unchanged, including fields not exposed by the editor

### Requirement: REQ-RLY-1790340340749310-003 — Reject incomplete profiles

The Mode Editor MUST reject missing credentials, invalid endpoint values, and unsupported kind-specific combinations before saving.

#### Scenario: Missing required secret

- **WHEN** a user tries to save a profile without the required password, key, or UUID
- **THEN** the editor shows a validation error and does not replace the saved profile

Each error MUST appear on the field that causes it and MUST say what is wrong. A range error MUST name the accepted form.

#### Scenario: Wrong Finalmask range

- **WHEN** the user enters `16-4` as the Finalmask random range
- **THEN** the range field shows the accepted form and limits, and other fields show no error

### Requirement: REQ-RLY-PARAMETER-HELP — Explain technical parameters on demand

The VLESS Reality, AmneziaWG and WARP Amnezia fields MUST offer an info button that opens the purpose and format of the parameter. The text MUST NOT stay on the screen. The button MUST have an accessible name that contains the field label.

#### Scenario: Look up a parameter

- **WHEN** the user taps the info button next to Reality short ID
- **THEN** a sheet shows what the ID does, its format and an example

### Requirement: REQ-RLY-1790340340749310-004 — Preserve saved identity

The Mode Editor MUST preserve the saved profile ID and kind during an edit and reject a stale save when the underlying profile changed concurrently.

#### Scenario: Concurrent profile update

- **WHEN** an existing profile changes after the editor opens and the user saves stale edits
- **THEN** the save is rejected without overwriting the latest profile

### Requirement: REQ-VLESS-CHAIN — Validate inline REALITY hops

The client MUST validate each inline hop and accept an empty short ID on either hop.

#### Scenario: Validate inline REALITY hops

- **WHEN** the editor migrates a chain with inline endpoints
- **THEN** the client must validate each inline hop and accept an empty short ID on either hop.

### Requirement: REQ-RLY-SERVER-OPTIONS — Edit and show every server option that is in effect

The editors MUST let the user edit the Hysteria2 certificate pin and port hopping, the AnyTLS certificate pin, the VLESS and VLESS Reality TLS fingerprint, the xHTTP connection limit, and the Snell keys. They MUST offer only values that the runtime accepts. They MUST show, without an editor, an unverified Hysteria2 certificate, a Hysteria2 realm name without its token, and the Mieru handshake mode and traffic pattern.

#### Scenario: Hysteria2 server without certificate verification

- **WHEN** a Hysteria2 server has verification off and no certificate pin
- **THEN** the editor shows a warning, and a valid pin removes it

#### Scenario: Hysteria2 port hopping

- **WHEN** the user enters ports such as `443,20000-30000` and an interval of at least 5 seconds
- **THEN** the profile saves both, and an empty port list turns hopping off

#### Scenario: Port hopping with a realm server

- **WHEN** a profile has a realm server and the user enters hopping ports
- **THEN** the editor rejects the combination before saving

#### Scenario: Unsupported MASQUE protocol for TCP

- **WHEN** a MASQUE server, or a MASQUE server used as a chain hop, has HTTP/3 as its TCP protocol
- **THEN** validation fails, and the MASQUE editor offers HTTP/2 as the replacement

#### Scenario: Add a Snell server

- **WHEN** the user selects Snell and enters an address, a port, and a pre-shared key
- **THEN** the editor saves a Snell profile, and the user key is optional
