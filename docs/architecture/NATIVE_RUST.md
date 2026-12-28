# Native Rust Workspace — Ownership & Dependency Direction

How the two Cargo workspaces are grouped, what they build, and which
way dependencies are allowed to point. This is the ownership map for the Rust
side of RIPDPI; for the whole-app picture see
[`ARCHITECTURE.md`](ARCHITECTURE.md).

Derived directly from [`native/rust/Cargo.toml`](../../native/rust/Cargo.toml),
[`native/rust/network/Cargo.toml`](../../native/rust/network/Cargo.toml), and
the `native/rust/crates/` and `native/rust/network/crates/` trees.

---

## Workspace facts

- The application workspace (`native/rust/`) excludes `network` and uses path
  dependencies on the pinned [ripdpi-network](https://github.com/po4yka/ripdpi-network)
  release. Each workspace has its own version, manifest and lock file.
  See [Two workspaces](#two-workspaces) and [ADR 0040](../adr/0040-network-cargo-workspace.md).
- **All crates** under `native/rust/crates/` and `native/rust/network/crates/`
  are declared as `[workspace]` members of their workspace — **no orphan
  directories, no missing members.**
- `edition = "2024"` and `license = "AGPL-3.0-only"` apply to both workspaces.
- Application build profiles include `release` (thin LTO, `panic = "abort"`, stripped),
  `android-jni` (inherits `release`, **fat LTO**, `opt-level = "z"`,
  `panic = "unwind"`), `android-jni-dev`, `bench`.
- `[patch.crates-io] boring-sys` points at `native/rust/network/vendor/boring-sys` — a
  vendored, pinned patch crate. It is **not** under `crates/` and **not** a
  workspace member; the BoringSSL ABI pin is load-bearing (see the comment on
  `boring`/`tokio-boring` in `Cargo.toml`).
- `ripdpi-tls-profiles` compiles BoringSSL only with its `boring` cargo
  feature (off by default). A crate that reads profile data, ECH policy, or the
  rustls blocklist declares the dependency without the feature; a crate that
  calls `configure_builder`, `build_connector`, `apply_kem_groups`,
  `install_cert_blocklist`, or the `*_boring` ECH methods enables it. See
  [ADR 0037](../adr/0037-tls-profiles-boring-feature.md).
- `ripdpi-relay-tls-transports`, `ripdpi-relay-core`, and
  `ripdpi-relay-session` compile the Tor backend (`ripdpi-tor`, Arti) only with
  their `tor` cargo feature (off by default). `ripdpi-relay-android` enables
  it. Without the feature a Tor configuration fails at backend construction
  with an `io::Error` whose source has `io::ErrorKind::Unsupported`. See
  [ADR 0038](../adr/0038-tor-relay-cargo-feature.md).
- The same three crates link the Snell client (`ripdpi-snell`,
  GPL-3.0-or-later) only with their `snell` cargo feature (off by default).
  `ripdpi-relay-android` enables it. Without the feature a Snell configuration
  fails at backend construction with `io::ErrorKind::Unsupported`. See
  [ADR 0041](../adr/0041-snell-relay-cargo-feature.md).
- `[workspace.metadata.ripdpi.group-dependencies]` is the one table of allowed
  dependency edges between crate groups (see [§3](#3-dependency-direction)).
  The network group rows are in `native/rust/network/Cargo.toml`;
  all other rows are in `native/rust/Cargo.toml`. The gate reads them as one
  table.

### Two workspaces

- Run a cargo command that names a network crate from `native/rust/network`
  (or with `--manifest-path native/rust/network/Cargo.toml`). Cargo does not
  test or lint a path dependency from the application workspace.
  `scripts/ci/run-rust-lint.sh`, `run-rust-workspace-tests.sh`, and
  `just fmt` run the two workspaces in turn.
- Cargo applies only the `[patch.crates-io]` table of the workspace that it
  resolves. `native/rust/Cargo.toml` and `native/rust/fuzz/Cargo.toml` repeat
  each network entry that their lock file needs, with a path into
  `network/vendor/`.
- These items must stay equal in the two workspaces: `rust-toolchain.toml`,
  `clippy.toml`, `rustfmt.toml`, `deny.toml`, `.config/nextest.toml`,
  `[workspace.package]` except for `version`, `[workspace.lints]`, and each shared
  `[workspace.dependencies]` entry. A crate in the two lock files must have a
  version in common. `scripts/ci/check_native_architecture_contracts.py` fails
  on a difference, on a missing patch entry, and on a network crate manifest
  path that points out of `native/rust/network/`. It does not read the
  manifests of the vendored forks or the paths in Rust sources.
- Change shared dependencies in [ripdpi-network](https://github.com/po4yka/ripdpi-network)
  first. Update the [source pin](ANDROID_LIBRARIES.md#update-a-library) and the
  application manifest and lock files together.

---

## 1. Production artifacts

Ten crates are artifact roots: nine Android-packaged artifacts plus the desktop-only `ripdpi` CLI. Other crates are reusable libraries; most are compiled **into** one or more artifact roots. Android artifacts are produced by the `ripdpi.android.rust-native`
convention plugin
([`build-logic/.../ripdpi.android.rust-native.gradle.kts`](../../build-logic/convention/src/main/kotlin/ripdpi.android.rust-native.gradle.kts)).

`:core:engine` uses `:core:engine-native` at runtime. The standard AAR uses
`buildPlayRustNativeLibs`. The extended AAR uses `buildRustNativeLibs` and
includes the root helper and nfqws2. Both variants package their own Lua
files from `native/rust/network/crates/dpi/ripdpi-strategy-config/assets`.
The table shows the extended tasks.

| Artifact | Crate (root) | Kind | Built by | Packaged as |
|----------|--------------|------|----------|-------------|
| `libripdpi.so` | `ripdpi-android` | `cdylib` | `:core:engine-native:buildRustNativeLibs` | `jniLibs/<abi>/` |
| `libripdpi-relay.so` | `ripdpi-relay-android` | `cdylib` | `:core:engine-native:buildRustNativeLibs` | `jniLibs/<abi>/` |
| `libripdpi-warp.so` | `ripdpi-warp-android` | `cdylib` | `:core:engine-native:buildRustNativeLibs` | `jniLibs/<abi>/` |
| `libripdpi-amneziawg.so` | `ripdpi-amneziawg-android` | `cdylib` | `:core:engine-native:buildRustNativeLibs` | `jniLibs/<abi>/` |
| `libripdpi-tunnel.so` | `ripdpi-tunnel-android` | `cdylib` | `:core:engine-native:buildRustNativeLibs` | `jniLibs/<abi>/` |
| `ripdpi-root-helper` | `ripdpi-root-helper` | `bin` | `:core:engine-native:buildRustRootHelper` | F-Droid and GitHub APK assets (`rootHelperAssets/bin/<abi>/`) — run via `su` |
| `ripdpi-naiveproxy` | `ripdpi-naiveproxy` | `bin` (`src/main.rs`) | NaiveProxy artifact task | jniLibs as `libripdpi-naiveproxy.so`, extracted at install and run from `nativeLibraryDir` as a subprocess helper |
| `ripdpi-cloudflare-origin` | `ripdpi-cloudflare-origin` | `bin` | Cloudflare-origin artifact task | jniLibs as `libripdpi-cloudflare-origin.so`, extracted at install and run from `nativeLibraryDir` as a subprocess helper |
| `ripdpi-webtunnel` | `ripdpi-webtunnel` | `bin` (`src/main.rs`) | Pluggable-transport asset task | jniLibs as `lib<upstreamBinary>.so` (name from `pluggable-transports.json`), run from `nativeLibraryDir` as a Tor PT managed-client helper |
| `ripdpi` | `ripdpi-cli` | `bin` | `cargo build` (desktop) | **Not** in the APK — macOS/Linux dev binary |

> **Native artifact map.** The Gradle plugin's artifact specs build five JNI
> `.so` libraries: `libripdpi.so`, `libripdpi-tunnel.so`,
> `libripdpi-relay.so`, `libripdpi-warp.so`, and `libripdpi-amneziawg.so`.
> Relay, WARP, and AmneziaWG ship as their own libraries, not as code linked
> into `libripdpi.so`.

First-level composition of each artifact root (direct internal dependencies):

- **`ripdpi-android`** → its `ripdpi-android-*` adapters + `android-support`
  + `ripdpi-owned-fetch` + `ripdpi-strategy-config` + `ripdpi-strategy-lua`.
- **`ripdpi-tunnel-android`** → `ripdpi-tunnel-core`, `ripdpi-tunnel-config`,
  `ripdpi-runtime-platform`, `ripdpi-telemetry`, `ripdpi-pcap`,
  `ripdpi-quality`, `android-support`.
- **`ripdpi-relay-android`** owns JNI handles and installs socket protection.
  `ripdpi-relay-session` selects and runs the relay in the network workspace.
  `ripdpi-relay-telemetry` in the application workspace adds host events and
  connection quality to the snapshot.
- **`ripdpi-warp-android`** connects the JNI request to `ripdpi-warp-core`
  and `ripdpi-warp-provisioning`. The host supplies a socket protector.
  The network workspace owns the direct and SOCKS transports, TLS and HTTP.
- **`ripdpi-amneziawg-android`** → `ripdpi-warp-core`, `ripdpi-native-protect`,
  `ripdpi-protect-registry`, `android-support`. Drives a user-configured AmneziaWG peer over the shared
  `ripdpi-warp-core` WireGuard + AmneziaWG data plane (no Cloudflare WARP
  provisioning); see [JNI_CONTRACT.md](JNI_CONTRACT.md).
- **`ripdpi-root-helper`** → `ripdpi-privileged-ops`, `ripdpi-ipfrag`,
  `ripdpi-root-helper-protocol`.

---

## 2. Crate groups

Each workspace uses the directory `crates/<group>/<crate>` to assign a crate
to a group. A crate changes group only when its directory moves.

| Group | Holds |
|-------|-------|
| `foundation` | Protocol primitives and ports that need no other group: packets, IP fragmentation, TLS profiles, SOCKS5, session state, network time, the socket-protection ports, the WS transport port, failure classification |
| `dns` | Encrypted DNS resolution, ECH configuration lookup, DNS morphing |
| `protocols` | Relay and tunnel protocol clients |
| `wireguard` | The WireGuard, WARP, and AmneziaWG data plane |
| `relay` | Relay multiplexing, TLS transports, and the relay core that composes the protocols |
| `platform` | The platform port, privileged operations, the root-helper protocol, device capabilities |
| `dpi` | Desync configuration, strategies, the desync planner and its runtime, protocol detection |
| `runtime` | The runtime API and decision ports, policy, the proxy runtime and its adapters, telemetry |
| `tunnel` | The TUN-to-SOCKS tunnel, its configuration, interception, and the TUN driver port |
| `diagnostics` | Diagnostics contracts, probe lanes, the runner, and the monitor engine |
| `ffi` | Shared handles, panic boundaries and native error payloads |
| `host` | Session composition and services for the host application |
| `apple` | The iOS packet engine, C headers and Swift link test |
| `android` | The JNI adapters and the `cdylib` roots |
| `helpers` | Helper executables that run as subprocesses |
| `dev` | Test support, fixtures, benchmarks, and the desktop CLI |

The **application workspace** owns `android`, `apple` and `helpers`. The
**network workspace** owns every other production group, including `platform`,
`dpi`, `runtime`, `tunnel`, `diagnostics`, `ffi` and `host`. Platform adapters
supply the callbacks and resources that the runtime needs.

Both workspaces have a `dev` group. Network tests use local fixtures and test
helpers, including `native-soak-support` and `quic-mtu-test-util`. The CLI,
benchmarks, soundness canaries, `repo-test-support` and
[Android contract tests](CONFIG_CONTRACTS.md#geosite-and-shared-fixtures)
stay in the application workspace.

Some crate READMEs and source comments name a layer from `L0` to `L8`. Those
labels are from the layout before the groups. They describe a role and are not
a rule: the group directory and the table in [§3](#3-dependency-direction) decide
what a crate can depend on.

---

## 3. Dependency direction

The two manifests define the allowed edges in
`[workspace.metadata.ripdpi.group-dependencies]`. Each row lists the groups
that a crate in that group can use as direct production dependencies.

The `apple` group can depend on `foundation`, `protocols`, `tunnel` and `ffi`. The `ffi`
group has no production dependencies on other groups. Both `android` and
`host` can use `ffi`. Only `dev` can depend on `apple`.
See [ADR 0042](../adr/0042-apple-ffi-groups.md).

Rules:

1. **Group edges.** A production dependency (normal or build, optional and
   target-specific ones included) from a crate in group X to a crate in group Y
   is permitted only if the row of X lists Y. Crates in one group can depend on
   each other. A development dependency has no group limit.
2. **Dependencies cross repositories in one direction.** Network crates,
   including their tests, must build without the application checkout.
   The protocol groups (`foundation`, `dns`, `protocols`, `wireguard` and `relay`)
   also stay independent of the runtime and platform groups.
3. **`dev` is for development dependencies only.** No row lists `dev`, so no
   production crate can depend on a `dev` crate. A `dev` crate can depend on
   any group.
4. **Each crate has a group.** A crate directly in either workspace's
   `crates/` directory, or in a directory that the table does not name, fails
   the gate. The vendored crates in `native/rust/network/vendor/` are outside the groups.
5. **JNI containment.** Only a crate in `android` can have a production
   dependency on `jni`, `android-support`, `android_logger`, or an `ndk-*`
   crate. See [§5](#5-crates-that-must-stay-androidjni-free).
6. **`cdylib` is for `android` only.** The `cdylib` artifact roots in
   [§1](#1-production-artifacts) are all in `android`. No other crate becomes a
   `cdylib`.
7. **Platform ports, not platform implementations.** `ripdpi-runtime-platform`
   and `ripdpi-native-protect` define the platform capability and protection
   ports. Core and runtime crates depend on the port; the `android` adapters and
   the privileged binary supply the implementation. The `protocols` and `relay`
   crates receive socket protection as a `SocketProtectionPolicy` value that
   carries its `ProtectCallback`. The process-global callback registry is
   `ripdpi-protect-registry` in the `platform` group, so the protocol groups
   cannot depend on it. The registry serves the composition roots only: the
   `android` adapters, `ripdpi-runtime-platform`, and the diagnostics probes.
8. **Contracts are a stable ABI.** A crate that carries a wire contract or a
   port (`ripdpi-runtime-api`, `ripdpi-strategy-trait`,
   `ripdpi-diagnostics-contracts`, `ripdpi-root-helper-protocol`, the config
   crates) has many consumers by design. Treat a change to its public types as a
   contract change; golden contract tests cover them.

**Enforcement.** `scripts/ci/check_native_architecture_contracts.py` (the
`native-contracts` pre-commit hook, also run in CI) reads the table and each
crate manifest and fails on a violation of rules 1 to 5. The message names both
crates and both groups. The same script and
`scripts/ci/check_runtime_crate_boundaries.py` also hold the narrower rules that
a group edge cannot express: limits between crates of one group (for example
the dependencies of `ripdpi-runtime-api` and `ripdpi-monitor-engine`), required
dependencies, and source-level checks. Run the gate locally with
`python3 scripts/ci/check_native_architecture_contracts.py`. Rules 6 to 8 are
not machine-checked; verify them in review.

---

## 4. Add or move a crate

1. Select the group from [§2](#2-crate-groups) by what the crate does and what
   it must depend on. If the crate needs an edge that its group does not have,
   it is in the wrong group or it mixes two concerns: split it. Do not add an
   edge to the table to make one crate fit.
2. Create `crates/<group>/<crate>` in the owning repository. Update `members`
   and `[workspace.dependencies]` in that workspace and document the crate's
   responsibility. For a network crate, [update the application pin](ANDROID_LIBRARIES.md#update-a-library)
   after release. Add a `network/` dependency path in the application manifest
   only if an application crate uses it.
3. To move a crate, move its directory with `git mv` and update each path that
   names it. The gate then checks the crate against the row of its new group.
4. A change to the table itself is an architecture decision. Record the reason
   in the change that edits it.

A crate stays separate only if it has a different heavy dependency, a different
platform, a different set of consumers, or it is an artifact root or a port. A
line budget is not a reason for a new crate.

---

## 5. Crates that must stay Android/JNI-free

Each crate outside the `android` group must not have a production dependency on
`jni`, `android-support`, `android_logger`, or an `ndk-*` crate. Development
dependencies are excluded.

Load-bearing cases: `ripdpi-runtime-platform` and `ripdpi-native-protect` are
the *platform ports*. They define the abstraction and stay JNI-free so that the
`android` adapters can implement them. `ripdpi-proxy-runtime`,
`ripdpi-tunnel-core`, `ripdpi-monitor-engine`, and `ripdpi-relay-core` are the
runtime cores compiled into the `.so` files, and they contain no JNI.

`scripts/ci/check_native_architecture_contracts.py` enforces this: it takes the
group of a crate from its directory, so the script has no list of crate names.

### Crates that must compile for iOS

`just check-ios` checks the portable network crates and the application
adapter `ripdpi-ios` for `aarch64-apple-ios` and `aarch64-apple-ios-sim`.
[The network check](../../native/rust/network/check_ios_crates.py) defines the
platform and host exclusions. The network manifest defines the relay and
standalone protocol sets in `workspace.metadata.ripdpi.protocol-profiles`.
Android selects Tor and Snell. The iOS relay profile selects Tor and excludes
Snell ([ADR 0041](../adr/0041-snell-relay-cargo-feature.md)).

The same check builds `ripdpi-tunnel-core` without default features. It
rejects production dependencies on JNI, Android, the TUN driver, the root
helper and privileged operations. The Apple SDK is required for C libraries.

`ripdpi-packet-io` owns the smoltcp device, bounded queues and the packet loop
lifecycle. Android supplies an owned descriptor to `run_tunnel_with_ready`.
A packet provider can pass a `PacketIo` implementation to `run_packet_tunnel`.
Both paths run the same session code. The provider must cancel the token and
wait for shutdown. The host tests exercise packet exchange and restart with
`PacketPipe`. They do not test an Apple Network Extension.

`ripdpi-tor` compiles for iOS only with the `[patch.crates-io] sysinfo` entry:
Arti's `tor-memquota` needs `sysinfo` 0.38.4, which does not compile for iOS,
so `native/rust/network/vendor/sysinfo` carries that release with the upstream iOS fix.
See [ADR 0039](../adr/0039-vendored-sysinfo-for-ios.md).

### iOS packet engine

`ripdpi-ios` links the tunnel without its privileged packet features. It owns
one current-thread runtime per session. For encrypted DNS, the application
workspace's `ripdpi-packet-dns` crate implements the tunnel relay for
`10.77.0.2`. It consumes the network resolver and handles UDP and TCP DNS
on that runtime. The Apple adapter and the tunnel
exchange complete IP packets through a bounded `PacketPipe`. The
[Apple contract](../specs/ios-packet-engine.md) defines the C entry points,
buffer ownership and shutdown order. The `ios-release` Cargo profile inherits
release optimization and enables panic containment at that boundary.

### iOS link and run proof

`ripdpi-ios-proof` (`native/rust/crates/apple/ripdpi-ios-proof`) is a `staticlib` with a hand-written C ABI over the `ripdpi-trojan` TCP client. It proves that the network crates and the vendored BoringSSL link for iOS and complete a TLS connection there. The `apple` group keeps this test library separate from the Android build. The C ABI only serves the link test.

`just ios-proof` (`scripts/native/ios-proof.sh`) is the one command. It builds the library for `aarch64-apple-ios-sim` and `aarch64-apple-ios`, packages `swift/build/RipdpiIosProofFFI.xcframework`, links the XCTest bundle for a device (link only, unsigned), starts the Trojan loopback of `local-network-fixture` on the Mac, and runs the XCTest target of the Swift package on an existing iPhone simulator. The test opens a Trojan session over TLS to the loopback of the Mac, sends a payload, and compares the echo; a second test checks that an untrusted certificate fails the handshake. `RIPDPI_IOS_SIMULATOR=<UDID>` selects the simulator; the script does not create or erase a device.

The proof has no CI job: it needs a cold BoringSSL build for two more targets and a simulator boot, which is too long for the `rust-ios-check` job. The script sets `IPHONEOS_DEPLOYMENT_TARGET=17.0`, but the build script of the vendored `boring-sys` does not pass a deployment target to CMake, so the BoringSSL objects are built for the SDK version and the linker warns for each of them (`was built for newer 'iOS' version`). The link succeeds; a release for an older iOS needs that build script to set `CMAKE_OSX_DEPLOYMENT_TARGET`. Nothing was run on a physical device, and the proof does not cover a packet tunnel extension, socket protection, or any protocol other than Trojan TCP.

---

## 6. Outer Android adapter crates

The crates in `native/rust/crates/android/` are the only crates that can use JNI
or `android-support`. They are of two kinds:

- **Artifact roots** (`cdylib`, one `.so` each): the `*-android` crates in the
  table of [§1](#1-production-artifacts).
- **Adapter libraries** linked into the roots: `android-support` and the
  `ripdpi-android-*` crates.

An adapter can be in `android` by role without a `jni` dependency of its own.

---

## 7. Root-helper / privileged crates

Privileged execution is opt-in (rooted devices, `root_mode_authorized`) and isolated
into a small set of crates:

| Crate | Role |
|-------|------|
| `ripdpi-root-helper` | Standalone `bin` — runs as uid 0, spawned via `su`; Unix-socket IPC with `SCM_RIGHTS` fd passing |
| `ripdpi-root-helper-protocol` | The Unix-socket IPC wire protocol shared by the helper and its in-app client |
| `ripdpi-privileged-ops` | Privileged raw-socket operations (FakeRst, MultiDisorder, IP fragmentation, raw IPv4/IPv6 emit) |

Closely related platform crates (capability-gated, **not** themselves
privileged binaries): `ripdpi-capabilities` (decides whether a privileged
emitter may run), `ripdpi-runtime-platform` (dispatches to the helper or to
local calls), `ripdpi-native-protect` (the `VpnService.protect` port) and
`ripdpi-protect-registry` (the slot that holds the registered callback). All non-root
features must degrade gracefully when root is unavailable — see
[AGENTS.md](../../AGENTS.md) § Project Rules and
[`.claude/rules/vpnservice-protect-invariant.md`](../../.claude/rules/vpnservice-protect-invariant.md).

---

## 8. Test, support, and local-debug crates

The crates in both `dev` groups provide test support, fixtures, benchmark
harnesses, and the desktop CLI (`ripdpi-cli`, the `ripdpi` binary for macOS and
Linux). None is a runtime artifact and none is in the APK. A production crate
can use a `dev` crate only as a development dependency
([§3](#3-dependency-direction), rule 3). When you reason about what ships,
exclude the `dev` group.

---

## Verified follow-up items

These are current source-state notes for triage. None block the build.

- **`ripdpi-relay-android` Kotlin counterpart exists** — `RipDpiRelayNativeBindings`
  is in `external/android-libraries/core/engine/src/main/kotlin/com/poyka/ripdpi/core/RipDpiRelay.kt`, and
  `RipDpiRelayNativeLoader` loads `"ripdpi-relay"`.
- **Library crates with no runtime consumer** — `ripdpi-protocol-detect` has no workspace consumer beyond its own crate entry and remains a prune candidate unless a feature or test plan wires it. `ripdpi-protocol-loopback` is test infrastructure consumed by `ripdpi-hysteria2`, so it is not part of this prune-candidate set.
- **Relay transport crates are wired** — `ripdpi-shadowsocks` and
  `ripdpi-trojan` are consumed by `ripdpi-relay-tls-transports`, which is
  consumed by `ripdpi-relay-core`; they are not prune candidates.

---

## Deeper docs

- [`ARCHITECTURE.md`](ARCHITECTURE.md) — whole-app architecture entrypoint.
- [`docs/native/README.md`](../native/README.md) — native module narrative and per-crate notes.
- [`docs/native/proxy-engine.md`](../native/proxy-engine.md),
  [`docs/native/tunnel.md`](../native/tunnel.md) — runtime internals.
- [`architecture/README.md`](README.md) — ownership-boundary notes, including
  `native-runner-and-platform-decomposition.md` and
  `post-poy7-decomposition-gradient.md`, which document the crate split.
- [`.claude/rules/llm-rust-prompts.md`](../../.claude/rules/llm-rust-prompts.md)
  — AI-diff acceptance gates.
