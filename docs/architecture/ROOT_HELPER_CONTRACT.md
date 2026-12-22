# Root Helper Contract

How RIPDPI performs privileged (uid-0) network operations on rooted devices —
the IPC protocol, the command set, the capability model, the session
authentication, and the **mandatory non-root fallback**.

Companion docs: [`ARCHITECTURE.md`](ARCHITECTURE.md),
[`NATIVE_RUST.md`](NATIVE_RUST.md), [`RUNTIME_MODES.md`](RUNTIME_MODES.md) §5,
[`FEATURE_EXTENSION_GUIDE.md`](FEATURE_EXTENSION_GUIDE.md) §7,
[`JNI_CONTRACT.md`](JNI_CONTRACT.md).

---

## Invariant — the non-root baseline

> **RIPDPI must fully function on non-rooted devices.** The root helper and
> every privileged operation are **opt-in behind the `root_mode_authorized`
> setting** (`AppSettings` proto field 135) and **must degrade gracefully**
> when root is absent or the helper fails to start. A privileged code path
> with no non-root fallback — a local non-privileged path, a clean error, or
> inert behavior — is a bug. See [`AGENTS.md`](../../AGENTS.md) § Project
> Rules.

Root mode is **off by default**. Enabling it never changes the default
non-root behavior of any other device; it only adds privileged paths the
runtime *may* select when capability probing confirms they work.

## What the root helper is

`ripdpi-root-helper` is a **standalone privileged ELF binary** — not a `.so`,
not JNI. F-Droid and GitHub APKs contain the helper. When the selected policy
uses the helper and the device has saved authorization, `RootHelperManager.kt`
extracts the binary from APK
assets, launches it via `su`, and the native runtime talks to it over a
Unix-domain socket. It runs as uid 0 and exists only to perform raw-socket /
`TCP_REPAIR` / IP-fragmentation operations an unprivileged Android process
cannot.

## Crate map

| Crate | Role | Layer |
|-------|------|-------|
| `ripdpi-root-helper-protocol` | The IPC wire protocol — `CMD_*` command constants, `HelperRequest`/`HelperResponse`, session-nonce validation, `SCM_RIGHTS` fd passing | L5 |
| `ripdpi-root-helper` | The privileged `bin` — socket setup, command dispatch + handlers, runs as uid 0 | L5 |
| `ripdpi-privileged-ops` | The privileged primitives (raw sockets, `TCP_REPAIR`, fragmentation, TTL) the helper — and the local fallback — execute | L5 |
| `ripdpi-capabilities` | The device-capability model that gates whether a privileged op may run | L5 |
| `ripdpi-runtime-platform` | Hosts the helper **client** (`root_helper_client.rs`), the `root_helper.rs` registry, and the `with_root_helper()`-gated dispatch with local fallback | L5 |
| `RootHelperManager.kt` (`:core:service`) | Kotlin lifecycle — asset extract, `su`-launch, socket-readiness poll, graceful stop | — |

## IPC transport

- A **Unix-domain socket** in the **filesystem namespace** —
  `<filesDir>/root_helper.sock`. The helper `bind`s the `UnixListener`, then
  `chown`s the socket to its parent directory's uid/gid, sets mode `0o600`
  (owner read/write only), and runs `restorecon` so the SELinux label allows
  the app uid to connect (`ripdpi-root-helper/src/main.rs`,
  `prepare_socket_for_app`).
- **Framing (protocol v5):** each JSON object is prefixed by a 4-byte big-endian
  payload length. Generic control frames and nonbulk requests keep the
  **8192-byte cap** (`MAX_MESSAGE_BYTES`). The `recv_icmp_wrapped_udp` response alone
  permits at most **263164 JSON bytes**: four bytes per u16-sized payload byte
  plus 1024 bytes for bounded metadata. This holds the full supported 65493-byte
  payload even when each octet serializes as `255`. Other responses keep the
  8192-byte cap. The client checks the additive preflight field
  `icmp_wrapped_udp_receive.max_response_bytes` before it delivers a receive
  command. A helper without that support is refused before it consumes data;
  response reads retain the total deadline and descriptor cleanup. Only `send_fake_tcp`,
  `send_ordered_tcp_segments` and `send_multi_disorder_tcp` requests can use the
  bounded bulk envelope below.
  Exact-size `recvmsg` loops
  preserve frame boundaries and SCM_RIGHTS data across `SOCK_STREAM` short
  reads; `send_message` completes short writes without resending the fd.
- **Request** — `HelperRequest { protocol_version: Option<u32>, command: String, params: Value,
  session_nonce: Option<String> }`. **Response** — `HelperResponse { ok: bool,
  error: Option<String>, data: Value, protocol_version: Option<u32>,
  capability_version: Option<u32> }` (`src/wire.rs`). The helper stamps every
  outgoing response with `PROTOCOL_VERSION` / `CAPABILITY_VERSION` from
  `wire.rs`. Both version fields are `#[serde(skip_serializing_if =
  "Option::is_none")]` and `#[serde(default)]` — a legacy client reads them
  as `None` at decode. Both ends then require the exact v5 protocol version
  before they trust a response or run an operation. The bundled client and
  helper binary must match. Protocol v5 requires an inbound Internet UDP
  descriptor on all three raw send requests. The client applies VPN protection to this
  socket before transfer. The helper copies its route mark to the raw socket
  and rejects a zero mark when protection is required. A v4 peer is rejected
  before a privileged operation.
- The client connects **per operation**, sends one JSON command plus, for the
  socket-bound commands, the relevant socket file descriptor via **`SCM_RIGHTS`**
  ancillary data. The helper replies with a JSON response and, for
  `TCP_REPAIR`-class operations, an optional **replacement fd** the client
  installs atomically with `dup3(O_CLOEXEC)` on Linux and Android.
- The helper gives a client 2 s in total to deliver its request frame, then
  shuts the connection down and does not run the request, also when its last
  bytes arrive at the deadline. Each read also times out after 1 s, and each write
  after 10 s. The helper serves one connection at a time, so these bounds keep a
  slow or stalled client from blocking other commands and shutdown. The client
  uses a 2 s total response budget for its pure protocol preflight and a 30 s
  budget for a command response. The receive loop applies the remaining budget
  to each read and rejects a frame completed at or after its deadline.
- The socket path is published to native code (`Tun2SocksConfig.packetBackendSocketPath`)
  **only after** the socket is confirmed connectable — never a stale path.

### Bounded TCP request payloads

The pure protocol preflight returns additive `data.bulk_tcp` limits. The client
checks these limits before it connects to send a bulk command or transfers its
socket descriptor. A legacy helper without this advertisement accepts only
control-sized requests. The version-four JSON byte arrays and command strings
remain unchanged; the advertisement does not change the capability-probe schema.

- The bulk JSON envelope is at most **1 MiB**. This holds three 65535-byte spans
  at the worst-case four JSON bytes per payload byte, plus bounded metadata.
- Each original, fake, secondary, or ordered payload span is at most **65535
  bytes**. The aggregate payload is at most **196605 bytes**.
- An ordered request has at most **64 segments**. Current fake-family emitters
  use at most four; this limit also bounds per-segment metadata.
- The request receiver checks the one-MiB length before allocation, then checks
  command and payload limits before dispatch. It can temporarily allocate up to
  one MiB for a nonbulk frame, but rejects a nonbulk frame above 8192 bytes.
- Rejected frames close any received descriptor. Session-nonce checks, protocol
  validation, and total request deadlines remain required.

## Session authentication — the nonce

Every request is gated by a per-launch **session nonce**; there is no other
handshake.

- `RootHelperManager.kt` generates **32 secure-random bytes** (`SecureRandom`),
  encodes them URL-safe Base64 without padding, and writes them to
  `<filesDir>/root_helper.sock.nonce` with owner-only read/write permission
  **before** launching the helper.
- The helper reads the nonce file **once at startup** and validates its shape
  with `valid_session_nonce` — **32–128 bytes**, ASCII `[A-Za-z0-9-_]` only
  (`ripdpi-root-helper-protocol/src/wire.rs`). An invalid nonce file aborts
  helper startup with `PermissionDenied`.
- The client loads the nonce from the `.nonce` file and includes it in the
  `session_nonce` field of **every** `HelperRequest`.
- The helper checks `session_nonce_matches` on every connection. On mismatch
  it **closes any received fd**, returns an error response, and does **not**
  dispatch the command.
- `stop()` and the nonce file are removed together; a new launch always mints
  a fresh nonce, so a stale socket cannot be reused across sessions.

## Command set — stable identifiers

The `CMD_*` string constants in
`native/rust/network/crates/platform/ripdpi-root-helper-protocol/src/commands.rs` are a **frozen
wire contract**. Every command is namespaced by the protocol version so a
stale helper rejects a newer request before privileged dispatch, including if
the helper is replaced between the preflight and the operation. Renaming or
repurposing a command is a breaking protocol change; the helper binary and the
client update in lock-step. **Adding a new command is out of scope for routine
work** (it is a deliberate, security-reviewed change).

| `CMD_*` | Wire string | Privileged operation | Client→helper fd | Helper→client reply fd |
|---------|-------------|----------------------|------------------|------------------------|
| `CMD_PROTOCOL_PREFLIGHT` | `v4/protocol_preflight` | Pure protocol-version handshake and bulk request limits; no capability probe or privileged operation | — | — |
| `CMD_PROBE_CAPABILITIES` | `v4/probe_capabilities` | Probe raw-socket / `TCP_REPAIR` support | — | — |
| `CMD_SEND_FAKE_TCP` | `v4/send_fake_tcp` | Emit a TTL-limited / decoy TCP segment | TCP socket fd | optional replacement fd |
| `CMD_SEND_FAKE_RST` | `v4/send_fake_rst` | Emit a fake TCP RST | TCP socket fd | — |
| `CMD_SEND_FLAGGED_TCP_PAYLOAD` | `v4/send_flagged_tcp_payload` | Send a TCP payload with overridden flags | TCP socket fd | optional replacement fd |
| `CMD_SEND_SEQOVL_TCP` | `v4/send_seqovl_tcp` | Send a sequence-overlapped TCP segment | TCP socket fd | optional replacement fd |
| `CMD_SEND_MULTI_DISORDER_TCP` | `v4/send_multi_disorder_tcp` | Send TCP segments out of order | TCP socket fd | optional replacement fd |
| `CMD_SEND_ORDERED_TCP_SEGMENTS` | `v4/send_ordered_tcp_segments` | Send explicitly ordered TCP segments | TCP socket fd | optional replacement fd |
| `CMD_SEND_IP_FRAGMENTED_TCP` | `v4/send_ip_fragmented_tcp` | Send an IP-fragmented TCP packet | TCP socket fd | optional replacement fd |
| `CMD_SEND_IP_FRAGMENTED_UDP` | `v4/send_ip_fragmented_udp` | Send an IP-fragmented UDP datagram | UDP socket fd | — |
| `CMD_SEND_SYN_HIDE_TCP` | `v4/send_syn_hide_tcp` | Experimental: SYN-hide TCP probe | UDP route source | — |
| `CMD_SEND_ICMP_WRAPPED_UDP` | `v4/send_icmp_wrapped_udp` | Experimental: UDP wrapped in ICMP | UDP route source | — |
| `CMD_RECV_ICMP_WRAPPED_UDP` | `v4/recv_icmp_wrapped_udp` | Experimental: receive ICMP-wrapped UDP | — | — |
| `CMD_SEND_RAW_IP_PACKET` | `v4/send_raw_ip_packet` | Send a caller-supplied raw IP packet on the protected route | UDP route source | — |
| `CMD_START_NFQWS2` | `v4/start_nfqws2` | Start the app's nfqws2 binary as root on queue 49379 and install the private IPv4/IPv6 mangle chains | — | — |
| `CMD_STOP_NFQWS2` | `v4/stop_nfqws2` | Stop nfqws2 and remove the owned chains | — | — |
| `CMD_NFQWS2_STATUS` | `v4/nfqws2_status` | Report the nfqws2 state | — | — |
| `CMD_SHUTDOWN` | `v4/shutdown` | Finish the in-flight request and exit | — | — |

Per-command parameter structs live in
`ripdpi-root-helper-protocol/src/params.rs` and are serialized into the
`params` JSON value. The experimental commands (`send_syn_hide_tcp`,
`send_icmp_wrapped_udp`, `recv_icmp_wrapped_udp`, `send_raw_ip_packet`) pass no
fd — the helper opens its own raw socket; they are `lab_diagnostics_only` tier.
The helper refuses a `send_raw_ip_packet` packet whose IP header does not match
the buffer or the target, or whose source and destination both are not
addresses of this host.

The helper verifies the backend executable and the requested bundled Lua files
against SHA-256 digests built into the helper for that ABI. It starts the executable
from an unnamed, root-owned file after closing its writer. The child gets verified
Lua content directly. Custom scripts and runtime Lua loaders are disabled.
The backend drops to the app UID before it runs the scripts.

This check starts after the root-helper process is running.

### Descriptor-driven request validation

Both the client (`ripdpi-runtime-platform::root_helper_client::transport`)
and the helper dispatch (`ripdpi-root-helper::dispatch`) pre-validate every
request against `command_descriptor::COMMAND_DESCRIPTORS` via
`validate_request(command, has_inbound_fd, params_present)`. The validator
returns a typed `DescriptorValidationError` — `UnknownCommand`, `MissingFd`,
`UnexpectedFd`, `MissingParams` — whose `Display` form is reused as the error
message on both sides. On the helper side, `UnexpectedFd` / `UnknownCommand`
/ `MissingParams` rejections explicitly `close(2)` any inbound `SCM_RIGHTS`
fd attached to the rejected request, closing the previous silent-leak path
where a non-fd command received an unexpected descriptor.

Per-handler `require_fd` / `decode_params` checks remain in place under the
validator as defence-in-depth — the validator catches first, but a future
refactor of either layer cannot silently disable the rule. The drift tests
`every_dispatch_arm_has_a_descriptor` (in `dispatch.rs`) and
`every_command_descriptor_has_a_dispatch_handler` (already present) pin the
bidirectional coverage.

### Packet send failures

A failed `v4/send_ip_fragmented_tcp`, `v4/send_ip_fragmented_udp` or
`v4/send_fake_rst` response carries typed `data` fields:
`error_kind` (the normalized Rust I/O kind), `raw_os_error` (an optional original
Linux errno in 1–4095), and `payload_commit_uncertain` (a required boolean).
`IpFragmentErrorData` owns this representation and its validation. The helper
copies a known send boundary; an untyped failure is uncertain. For fake RST,
uncertainty also covers a socket that could not leave TCP repair mode.

The client preserves both the normalized kind and an original errno. For example,
an unavailable capability remains `Unsupported` with nested `EPERM`; it must not
turn back into `PermissionDenied`. Only an explicit pre-send boundary can permit
strategy fallback. UDP permits the plain-datagram fallback only for a confirmed
pre-send `InvalidInput` error. Other UDP failures remain terminal.
A legacy null `data` response or malformed metadata cannot
claim that no packet left. Malformed metadata is a terminal `InvalidData` error;
unknown in-flight failures retain uncertain delivery at the runtime adapter.

### File-descriptor passing

`SCM_RIGHTS` carries at most **one fd per message** in each direction
(`scm_rights.rs`). For the socket-bound commands the client sends the live
`TcpStream` / `UdpSocket` fd so the helper operates on the *same* kernel
socket. `TCP_REPAIR`-class commands may return a **replacement fd**; the
client installs it over the original descriptor via
`ripdpi_privileged_ops::swap_replacement_fd`. The distinct-fd path uses
`dup3(O_CLOEXEC)` and closes the temporary descriptor on success or error. If
both numbers are equal, it retains the caller-owned descriptor and sets
`FD_CLOEXEC`. The working socket must not be inherited after exec.

Before adoption, the helper checks that a socket-bound command received an
IPv4 or IPv6 socket with the required TCP or UDP protocol. TCP also requires
a connected peer. Files, Unix sockets, and mismatched transports are rejected;
the received copy is closed. Version, nonce, parse, and timeout errors also
release received descriptors.

An ordered TCP batch cannot allocate from an unchecked advertised length.
The helper validates genuine segment ranges and bounds the original length
by the supplied genuine bytes before allocation. It checks full coverage
before a privileged operation. Overlapping genuine segments and zero-length
batches containing only fake segments retain their existing semantics.

## Capability probing & gating

`probe_capabilities` returns a JSON capability set —
`{ "raw_ipv4": bool, "raw_ipv6": bool, "tcp_repair": bool }`. The runtime
converts this into typed capability outcomes; `ripdpi-capabilities` models
them. A privileged op is attempted only if `probe_capabilities` advertised the
capability it needs — capability checks decide whether an emitter runs, they do
not change the tactic taxonomy. Tactics are tiered `non_root_production` /
`rooted_production` / `lab_diagnostics_only` (see
[`architecture/README.md`](README.md)).

## Helper lifecycle — `RootHelperManager.kt`

`RootHelperManager` (`core/service/.../service/packetbackend/RootHelperManager.kt`) owns the
Kotlin side. The extended packet backend calls `syncRootMode` when it applies
the selected policy. It starts the helper only with saved authorization and
a policy that uses it. Ordinary strategies leave the helper idle.

**Start** (`start()`):
1. Extract `ripdpi-root-helper` from APK assets (`bin/<abi>/ripdpi-root-helper`)
   to `<filesDir>/ripdpi-root-helper`, owner-executable.
2. Stop a predecessor through its own socket and existing nonce. A live or
   uncertain predecessor blocks startup; retain its endpoint and nonce for retry.
3. Mint and write a new session nonce for each launch attempt. Start the helper
   and poll its socket at 100 ms intervals. Each readiness check has up to
   3000 ms within a 6500 ms startup budget. Cleanup has its own deadline.
4. Publish the socket after readiness. Before another attempt, confirm that the
   previous launcher exited; retain ownership if it did not.

**`su` invocation.** Candidates are `su`,
`/system/xbin/su`, `/system/bin/su` (absolute paths filtered by `canExecute()`).
Each is tried in two forms — `su -c exec <helper>` (Magisk-style) and
`su 0 sh -c exec <helper>` (AOSP-style) — for up to six attempts. The helper
argv is `ripdpi-root-helper --socket <path> --session-nonce-file <path>`, with
each path shell-quoted.

**Stop** (`stop()`): request authenticated shutdown through the owned endpoint
with a bounded socket exchange. Destroy only the retained launcher process;
wait up to 1 s before forced termination and confirm exit. If the endpoint or
process may still be live, retain ownership and report cleanup pending. Remove
the socket and nonce only after cleanup succeeds. Cleanup never signals a
process by its global name. The helper handles `SIGTERM`, `SIGHUP`, and `SIGINT`
and completes owned backend cleanup before exit.

Kotlin readiness and requests share `RootHelperSocketDeadline`. It sets the
socket timeout before connect, arms a total deadline that shuts down the owned
socket, and rejects late completion even if the scheduler runs late. A host
TCP fixture checks this timing code; Android Unix-socket and root acceptance
remain separate checks.

**Lifecycle binding:** Applying a policy reconciles the helper with the live
authorization. The active service observes authorization changes and helper
exit. It replaces the policy on revocation or failure, preserves the VPN
barrier during replacement, and reports pending cleanup if stopping fails.
After helper failure, the settings screen offers an explicit retry.

## Non-root fallback contract

Every privileged dispatch in `ripdpi-runtime-platform` checks
`with_root_helper()` (`root_helper.rs`) first; the helper registry is a
generation-guarded `RwLock<Option<...>>`. `with_root_helper()` returns `None`
when no helper is registered — which the dispatch site treats as the signal to
take the **local non-privileged path**. A root-only tactic whose local path is
itself unavailable on the device must produce a clean "unavailable" outcome or
`io::Error`, never a crash. The reachable-helper wrapper permits local fallback
only when delivery is known not to have occurred, including failed pure
preflight. An error after command delivery is returned without a blind local
retry, which could duplicate an operation.

For `v4/send_seqovl_tcp`, a failed response may include additive
`data.seqovl_safe_refusal` metadata: `invalid_input`, `would_block`,
`unsupported`, or `permission_denied`. The raw sender reserves these outer
error kinds for a proven refusal before emission with TCP repair restored.
The client preserves that kind only for this command. Errors after a possible
send, repair-restoration errors, missing metadata, unknown labels and malformed
values remain terminal. Old helpers remain compatible and keep their errors
terminal. No protocol-version change is needed for this optional data field.
After a seqovl request is delivered, a lost or invalid reply and a failed fd
replacement are terminal `Other` errors. First-write classification must not
retry the original request when genuine commit is unknown.

**Fallback audit.** Every `with_root_helper()` dispatch site in
`ripdpi-runtime-platform` was verified to have an explicit local fallback:

| Dispatch site | Privileged commands | Fallback |
|---------------|---------------------|----------|
| `fake_send/root_helper_dispatch.rs` → callers `fake_send/{fake_rst,fake_tcp,flagged_payload,ordered_segments,seqovl}.rs` | `send_fake_rst/tcp`, `send_flagged_tcp_payload`, `send_ordered_tcp_segments`, `send_seqovl_tcp` | `if let Some(result) = …dispatch::send_*(…) { return result }` → local `ripdpi_privileged_ops::send_*` |
| `ip_fragmentation/tcp_fragment.rs` | `send_ip_fragmented_tcp` | `if let Some(result) = with_root_helper(…) { return result }` → local `ripdpi_privileged_ops::send_ip_fragmented_tcp` |
| `ip_fragmentation/multi_disorder.rs` | `send_multi_disorder_tcp` | `if let Some(result) = with_root_helper(…) { return result }` → local `ripdpi_privileged_ops::send_multi_disorder_tcp` |
| `ip_fragmentation/udp.rs` | `send_ip_fragmented_udp` | same |
| `ip_fragmentation/capabilities.rs` | `probe_capabilities` | `with_root_helper(…)` → local `probe_ip_fragmentation_capabilities` |
| `experimental_tier3.rs` | `send_syn_hide_tcp`, `send_icmp_wrapped_udp`, `recv_icmp_wrapped_udp`, `send_raw_ip_packet` | `if let Some(result) = with_root_helper(…) { return result }` → local `ripdpi_privileged_ops::*` |

The `root_helper_dispatch.rs` functions return `Option<io::Result<()>>` — a
`None` is the rooted-vs-non-root branch, never an error. On the Kotlin side,
`RootHelperManager.start()` returns `null` after a startup failure (no `su`,
`su` denied, socket never connectable) only when cleanup completes. The native
runtime then receives `rootHelperSocketPath: null`, no client is registered,
and `with_root_helper()` returns `None`. If cleanup remains pending, startup
propagates `RuntimeCleanupPendingException`, retains ownership, and blocks
activation and retry. This establishes a code path for local fallback after
confirmed cleanup; device capability and packet delivery still require their
own acceptance evidence.

## Security posture

The helper is a **uid-0 process boundary** — treat every request as untrusted,
validate aggressively, and route protocol changes through security review. The
session nonce confines the socket to the launching app session. The helper runs
outside the app, so it cannot call `VpnService.protect()`, and its commands
carry no protect path. Instead, every raw socket that a command with an app
socket opens (fake, flagged, seqovl, ordered segments, fake RST, ipfrag,
multidisorder) copies that socket's `SO_MARK`. On Android the mark carries the
network selection and, after `VpnService.protect()`, the VPN-bypass bit, so the
crafted packets route like the protected app socket. Raw sends never open a
second TCP socket. The experimental tier-3 commands (`send_raw_ip_packet`,
`send_syn_hide_tcp`, `send_icmp_wrapped_udp`, `recv_icmp_wrapped_udp`) receive
no app socket, so their raw sockets have no mark and are not protected while a
VPN is active. See [`.claude/rules/vpnservice-protect-invariant.md`](../../.claude/rules/vpnservice-protect-invariant.md).

## Adding a privileged operation

See [`FEATURE_EXTENSION_GUIDE.md`](FEATURE_EXTENSION_GUIDE.md) §7 — add the
`CMD_*` constant + param struct to `ripdpi-root-helper-protocol`, the handler
to `ripdpi-root-helper`, the primitive to `ripdpi-privileged-ops`, the
`with_root_helper()`-gated dispatch **with a local fallback** to
`ripdpi-runtime-platform`, and advertise the capability through
`probe_capabilities`. A new privileged operation is a security-reviewed change,
not routine work.

---

## Cross-references

| Topic | Source |
|-------|--------|
| Crate taxonomy & dependency direction | [`NATIVE_RUST.md`](NATIVE_RUST.md) |
| Root-helper runtime flow | [`RUNTIME_MODES.md`](RUNTIME_MODES.md) §5 |
| Adding a privileged operation | [`FEATURE_EXTENSION_GUIDE.md`](FEATURE_EXTENSION_GUIDE.md) §7 |
| `VpnService.protect()` invariant | [`.claude/rules/vpnservice-protect-invariant.md`](../../.claude/rules/vpnservice-protect-invariant.md) |
| Root Helper IPC narrative | [`AGENTS.md`](../../AGENTS.md) § Root Helper IPC |
