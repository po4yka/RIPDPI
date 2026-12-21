# Android engine archive specification

## Purpose

An application can load and restart the Android engine from an external native archive.

## Requirements

### Requirement: REQ-ENGINE-ARCHIVE — External builds must verify the native runtime

The producer MUST check the JNI exports of each native library against its baseline.
It MUST store the engine version, Kotlin JNI source digest, network commit, edition,
build type, ABIs and archive SHA-256 in a manifest next to each native AAR.

#### Scenario: A build reuses compiled libraries

- **WHEN** CI supplies compiled JNI libraries
- **THEN** the build MUST check their SHA-256 digests, edition and ABI against the
  original shard manifest and reject a different network commit or JNI source digest.

#### Scenario: A client assembles an APK

- **WHEN** a client supplies a native archive directory
- **THEN** the engine build MUST reject a missing or incompatible manifest, a changed
  archive, a missing library, a wrong CPU architecture or an absent requested ABI.

### Requirement: REQ-ENGINE-CLIENT — An independent application must exercise the engine

#### Scenario: A client restarts the native proxy

- **WHEN** the standalone consumer starts the native proxy on loopback
- **THEN** it MUST wait for readiness and receive the SOCKS5 greeting response.
- **AND** it MUST stop the proxy, repeat the exchange with the same instance and
  port, and stop the proxy again.
