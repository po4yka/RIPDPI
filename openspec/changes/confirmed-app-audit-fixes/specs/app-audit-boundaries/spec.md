## ADDED Requirements

### Requirement: REQ-AUDIT-JNI — Honor the JVM and callback contracts

Each library MUST initialize with the JVM ABI. A JNI error or panic MUST NOT report successful strategy validation. The minified VPN service MUST retain the callback that resolves host names.

#### Scenario: A release starts native VPN DNS

- **WHEN** the JVM loads its native library and native VPN code invokes the hostname callback
- **THEN** library initialization follows the JVM ABI and the callback is available under its JNI name

#### Scenario: Validation fails in JNI

- **WHEN** a JNI validator encounters an internal failure
- **THEN** the caller receives a failure

### Requirement: REQ-AUDIT-IMPORT — Restrict import access

Support settings MUST accept only approved fields and values. The confirmation UI MUST conceal secret values. The file importer MUST authorize resolved external providers before it reads their content.

#### Scenario: An import exceeds its authority

- **WHEN** a support patch requests a protected setting or a content URI has an ambiguous or unauthorized provider
- **THEN** the app refuses the operation before writing settings or opening the provider

### Requirement: REQ-AUDIT-PRIVACY — Protect shared and deleted data

Shared diagnostic text MUST use the diagnostic redaction policy. App data reset MUST stop active capture and remove its stored captures and prepared archives. Keylog removal MUST remain inside the application's designated keylog directory.

#### Scenario: Share or reset diagnostics

- **WHEN** the user shares a summary or resets app data
- **THEN** the share excludes protected diagnostic values and a successful reset removes the stored capture and archive files

### Requirement: REQ-AUDIT-LIFECYCLE — Preserve ownership during service transitions

Failed VPN stop MUST retain each object that still needs cleanup. Relay startup MUST share a stable, bounded readiness result with its waiter. Cancellation MUST release pending start reservations and clean up owned subprocesses.

#### Scenario: Cancellation or a partial stop

- **WHEN** start is cancelled or native shutdown fails
- **THEN** the app releases the start reservation and retains any incomplete teardown for retry

### Requirement: REQ-AUDIT-SOCKETS — Check peer identity and require active VPN protection

Local protection requests MUST come from an authorized peer. Privileged outbound sockets under an active VPN MUST use the active protection policy before sending.

#### Scenario: The peer or protection fails validation

- **WHEN** a local peer fails admission or a privileged send cannot establish required VPN protection
- **THEN** the operation fails before it handles client descriptors or sends packets

#### Scenario: The helper starts the managed backend

- **WHEN** the managed backend opens profile files or the helper checks its PID file
- **THEN** the backend accesses profile files under the app identity, and the helper uses its pinned directory and a bounded regular-file read for the PID file
