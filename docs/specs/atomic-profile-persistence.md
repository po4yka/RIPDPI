# atomic-profile-persistence Specification

## Purpose
Keep related profile data consistent across failures, process restart, backup
restore and concurrent activation while retaining local secret protection.

## Requirements

### Requirement: REQ-PERSIST-ATOMIC — Atomic profile mutations

The application MUST commit metadata, secrets, group membership, saved selection
and profile-derived settings in one Room transaction. Failure or cancellation before
commit MUST leave the complete previous persistent state. Readers MUST NOT observe partial
commits, and persistence MUST NOT require an application write-ahead journal.

#### Scenario: A write fails after its first record

- **WHEN** a profile mutation fails after writing metadata but before all related
  records have been written
- **THEN** the previous metadata, secrets, groups, selection and settings remain
  visible both immediately and after reopening the database.

#### Scenario: A complete mutation succeeds

- **WHEN** all writes in a profile mutation commit
- **THEN** readers and observers receive the complete new state.

#### Scenario: Cancellation arrives after commit

- **WHEN** the caller is cancelled after SQLite commits the transaction
- **THEN** the complete new state remains saved, and receipt publication that must
  precede the next authority transition has already finished under the same lock.

#### Scenario: Saved groups exceed the Android cursor window

- **WHEN** the encrypted group record is larger than the 2 MB row limit of an
  Android cursor window
- **THEN** reads and observers MUST return the complete record, also for a record
  that an earlier version wrote.

### Requirement: REQ-PERSIST-BACKUP — Transactional backup and reset

The application MUST read a private backup from one database snapshot and replace
or clear related profile state in one transaction. It MUST NOT use snapshot retry
loops or captured rollback after-images to simulate atomic persistence.

#### Scenario: A stored credential cannot be read

- **WHEN** a FULL export cannot read a stored profile or its credential
- **THEN** export MUST fail before writing the archive. It MUST preserve the live
  data. SHARE MUST still omit private profiles without reading their credentials.

#### Scenario: Two restored groups have the same ID

- **WHEN** a backup contains a repeated group ID, even across different group types
- **THEN** restoring groups MUST fail and preserve the existing groups and member choices.

#### Scenario: A restored selector has different members

- **WHEN** a restore replaces a group with the same ID
- **THEN** it MUST keep a valid manual choice. If that member is missing, it
  MUST select the restored default or first member as an automatic choice.
  An empty group or a group that is no longer a selector MUST lose its active
  status and saved choice in the same transaction.

#### Scenario: A group member also appears in the profile list

- **WHEN** FULL export receives the same profile in a group and the profile list
- **THEN** it MUST write that profile once, in the group. It MUST retain other
  profiles in the top-level list. SHARE MUST remove group members and export
  only the permitted profile fields. Restore MUST read both locations.

#### Scenario: A shared backup contains subscription groups and routes

- **WHEN** the user exports a SHARE backup
- **THEN** the app MUST omit account data, migration keys, server tags, settings
  and each rule that selects an app or process. It MUST keep other routes.
- **AND** the app MUST tell the user that group names and routes can remain visible.
- **AND** the encrypted FULL backup MUST keep the complete subscriptions and rules.

#### Scenario: A route in the archive has an unknown network or outbound

- **WHEN** a rule has an unknown network, an invalid outbound ID or an unknown outbound kind
- **THEN** preview and restore MUST reject the archive before any store changes.
- **AND** a valid legacy numeric outbound MUST keep its original meaning.

#### Scenario: The archive contains no usable server

- **WHEN** a SHARE archive lists servers but its groups have no members, or its
  groups have neither members nor subscription links
- **THEN** restore MUST keep the saved servers, groups and credentials. It MUST
  still restore the routes from the archive, and the preview MUST report that no
  server can be restored.

#### Scenario: A backup weakens protection

- **WHEN** the selected categories of a backup set an unlisted DNS server, a
  private CA certificate, an insecure SNI, a strategy-pack rollback, traffic
  outside the VPN beyond the built-in app list, or rules that bypass the VPN
- **THEN** the preview MUST name each of them before the user confirms.
- **AND** a built-in DNS provider name MUST NOT hide a different server.

#### Scenario: A backup carries another app lock state

- **WHEN** a restore replaces the settings
- **THEN** app lock, its PIN and its reset notice MUST stay as they are on this device.

#### Scenario: Restore fails

- **WHEN** a restore fails before database commit
- **THEN** the complete previous profile state remains available.

#### Scenario: A reset has committed

- **WHEN** the app restarts after a successful reset
- **THEN** obsolete preferences cannot restore deleted profiles or credentials.
- **AND** the strategy editor MUST have no saved drafts from before the reset.
- **AND** the learned hosts and the stored local DNS choices MUST be gone, and an
  engine that stops later MUST NOT bring the learned hosts back.
  The reset MUST preserve unrelated files in the no-backup directory.

### Requirement: REQ-PERSIST-SECURITY — Secret protection and runtime authority

The application MUST store secret-bearing values as Android Keystore encrypted
data, including settings tokens and group subscription credentials. A failed
mutation MUST NOT publish a successful activation capability. A newer Stop command
MUST supersede an older activation. Non-secret direct-boot state MUST remain
available before credential unlock.

#### Scenario: Stop races with a suspended write

- **WHEN** Stop arrives while a profile activation write is suspended
- **THEN** the older activation cannot start or resume a connection.

#### Scenario: Inspect database storage

- **WHEN** profiles with credentials and settings tokens are committed
- **THEN** those secrets do not occur as plaintext in the database or its WAL.

### Requirement: REQ-PERSIST-MIGRATION — One-time legacy import

The application MUST import existing profile stores and pending legacy mutation
intent before exposing migrated data. Import and its completion marker MUST commit
together. An unreadable source MUST fail closed without marking import complete
or deleting the source. A completed import MUST never run again after reset.

#### Scenario: Import is interrupted

- **WHEN** import fails before commit
- **THEN** legacy data remains intact and the next attempt can retry the import.

#### Scenario: A legacy journal contains a partial mutation

- **WHEN** the app imports stores with a pending mutation
- **THEN** it exposes one consistent final state and does not expose the partial
  legacy state as a completed migration.
