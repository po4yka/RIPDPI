## Purpose

Keep the Rust workspace and the Kotlin modules as deep modules with narrow interfaces, with group boundaries that let the network code move to a separate repository and an iOS host.

## ADDED Requirements

### Requirement: REQ-STRUCT-GROUPS — Crate groups and allowed edges

Each workspace crate MUST be in exactly one group directory under `native/rust/crates/`. A production dependency between two groups MUST be in the single table of allowed group edges. The gate MUST fail on an edge that is not in the table.

#### Scenario: Forbidden group edge

- **WHEN** a crate in `dns` adds a production dependency on a crate in `diagnostics`
- **THEN** the native architecture gate fails and names the two crates

### Requirement: REQ-STRUCT-NET-ENGINE — Network groups do not use engine groups

The groups `foundation`, `dns`, `protocols`, `wireguard`, and `relay` MUST NOT have a production dependency on a crate in another group, except on each other in the allowed direction.

#### Scenario: Network crate uses an engine crate

- **WHEN** a crate in `relay` adds a production dependency on a crate in `runtime`
- **THEN** the gate fails

### Requirement: REQ-STRUCT-WIDE-DIR — Directory width

A source directory in scope MUST contain no more than 15 members. A member is a source file or a subdirectory that contains source files. Test code counts.

#### Scenario: Directory with too many members

- **WHEN** a source directory in an enforced scope has 16 members
- **THEN** the structure gate fails and prints the directory and the count

### Requirement: REQ-STRUCT-CYCLES — No sibling cycles

Sibling Rust modules in one crate MUST NOT use each other in a circle. Sibling Kotlin packages in one Gradle module MUST NOT import each other in a circle.

#### Scenario: Two sibling modules use each other

- **WHEN** module `a` names an item of sibling module `b` and `b` names an item of `a`
- **THEN** the structure gate fails and prints the members of the circle

#### Scenario: Cycle hidden by a re-export

- **WHEN** the same two modules reach each other through a re-export in the parent module
- **THEN** the structure gate still fails

### Requirement: REQ-STRUCT-DEPTH — Deep Rust modules

For Rust code in an enforced scope, the gate MUST fail on a `tangle`, a `field-leak`, and a `shallow-module`, as `design.md` defines them.

#### Scenario: Field used outside its type

- **WHEN** code outside a struct writes to, indexes, or calls a method on a field that the struct guards, directly or through a getter
- **THEN** the structure gate fails and prints the field and each use

### Requirement: REQ-STRUCT-NO-EXCEPTIONS — No baseline and no allowlist

The structure gates MUST NOT read a baseline file or an allowlist file. A scope is either enforced or reported. When the epic closes, all scopes MUST be enforced and the scope switch MUST be removed.

#### Scenario: Attempt to record an exception

- **WHEN** a change adds a file or an option that exempts one violation from a structure gate
- **THEN** the gate self-test fails

### Requirement: REQ-STRUCT-JNI-THIN — JNI crates only marshal

A crate in the `android` group MUST contain only JNI entry points, type conversion, and Android adapters for ports. Session state, protocol logic, and configuration logic MUST be in a crate that does not depend on `jni`.

#### Scenario: Session logic in a JNI crate

- **WHEN** a crate in `android` defines a session state machine
- **THEN** review rejects the change and the logic moves to the `host` group

### Requirement: REQ-STRUCT-PLATFORM-PORT — Engine groups use platform ports

Production code in the groups `dpi`, `runtime`, `tunnel`, and `diagnostics` MUST NOT call `libc` or `nix` directly. It MUST use a port that the `platform` group owns.

#### Scenario: Direct OS call in an engine crate

- **WHEN** production code in `runtime` contains a `libc::` path
- **THEN** the gate fails and names the file

### Requirement: REQ-STRUCT-BEHAVIOR — Behavior and contracts stay the same

The structure work MUST NOT change JNI symbol names, wire formats, storage schemas, or user-visible behavior.

#### Scenario: Kotlin class with a native method

- **WHEN** a Kotlin class that declares an `external fun` is in a package that the work reorganizes
- **THEN** the class keeps its fully qualified name, or the Rust export changes in the same commit and the JNI contract tests pass
