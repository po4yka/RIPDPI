# thin-jni-crates Specification

## Purpose

The JNI crates only marshal between Java and Rust, so the session, configuration, and protocol logic can run in a host without the JVM.

## Requirements

### Requirement: REQ-W2HOST-THIN — JNI crates only marshal

Each production module of a crate in the `android` group MUST use `jni` types, or hold only `impl` blocks of port traits from other groups and `From` or `TryFrom` conversions. Crates in `host` and the groups above it MUST NOT depend on `jni`.

#### Scenario: Session logic in a JNI crate

- **WHEN** a production module of an `android` crate holds logic that uses no `jni` type
- **THEN** the enforced thin-JNI gate fails and names the module.

### Requirement: REQ-W2HOST-CONTRACT — The JNI contract stays the same

The move MUST NOT change any exported `Java_*` symbol, JNI descriptor, Kotlin class name that declares an `external fun`, or golden contract output.

#### Scenario: A moved session crate

- **WHEN** the tunnel session logic moves to `host`
- **THEN** the JNI contract tests and the golden contracts pass without a new or changed fixture.
