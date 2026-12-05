# Diagnostics & Monitor Architecture

How RIPDPI scans a connection target, probes strategies, and produces a typed
verdict — and how the diagnostics and monitor crates are layered, registered,
and bound to the Android service lifecycle.

Companion docs: [`ARCHITECTURE.md`](ARCHITECTURE.md),
[`NATIVE_RUST.md`](NATIVE_RUST.md) (crate groups),
[`RUNTIME_MODES.md`](RUNTIME_MODES.md) §3 (raw-path vs in-path scans),
[`JNI_CONTRACT.md`](JNI_CONTRACT.md) (the Kotlin/Rust boundary),
[`FEATURE_EXTENSION_GUIDE.md`](FEATURE_EXTENSION_GUIDE.md) §3 (adding a probe).

> **Crate-name note.** The old monolithic `ripdpi-monitor` crate no longer
> exists. It was decomposed into the `ripdpi-monitor-*` engine/adapter family
> and the `ripdpi-diagnostics-*` probe family described below. Treat any doc
> still saying `ripdpi-monitor` as historical.

---

## What diagnostics does

A scan probes each connection target independently and produces a typed
**verdict**, stored per network fingerprint and replayed when the network is
seen again ([`GLOSSARY.md`](GLOSSARY.md)):

- `TRANSPARENT_WORKS` — raw path works, no intervention needed. Only a
  measured transparent success on a raw-path scan produces it.
- `OWNED_STACK_ONLY` — works only via the app's owned TLS stack. Scans do not
  derive it at present; stored capability records and the native runtime still
  read it.
- `NO_DIRECT_SOLUTION` — on-device mutation cannot recover it; relay required.

`IP_BLOCK_SUSPECT` is not a verdict. It is a transport class (and
`IP_BLOCKED` a reason code) that can accompany a verdict. Only raw-path scans
produce verdicts and direct-path capability records; an in-path scan measures
the active tunnel or proxy.

Scans run in two path modes (see [`RUNTIME_MODES.md`](RUNTIME_MODES.md) §3):
**raw-path** (VPN stopped, direct connection) and **in-path** (through the
active RIPDPI VPN or local proxy on Android). Scan kinds include `quick_v1` (fast recommendation) and
`full_matrix_v1` (audit with rotating target cohorts).

## Selective availability matrix

The manual `selective-availability-matrix` profile compares declared-available,
domestic, global and optional user targets. `selectiveMatrix` is an optional
version-1 request configuration of the engine wire schema (`DIAGNOSTICS_ENGINE_SCHEMA_VERSION`). Old profiles do not schedule
its `SELECTIVE_AVAILABILITY` task family. It does not run in background audits.

Each round visits the cohorts in order. An attempt records DNS, TCP, verified
TLS, HTTP status and bounded body completion. The runner resolves once, rejects
non-public addresses and pins the admitted IP for direct or SOCKS connections.
TLS and the HTTP Host retain the target hostname. Redirects are not followed.
HTTP server errors, invalid certificates and incomplete bodies cannot establish
selectivity. No response body, cookie or arbitrary header is stored.

Limits are 10 targets, 3 repeats, 64 KiB body and 16 KiB headers per attempt,
2 MiB combined response budget and 120 seconds per matrix. The default catalog
uses 6 targets with 2 repeats. Users can add up to 4 public hostnames for a
single manual scan. User targets do not establish control independence.

The IPv4 subnet tool measures TCP and HTTPS for each sampled address. In its
CSV, `sampled_count` is the number tested and `alive_count` is the number with
an observed TCP connection. `https_response_count` includes all HTTP statuses
received over verified TLS. Its subset `https_success_count` counts HTTP 2xx.
`tls_failure_count` counts observed TLS failures after TCP connection. The
legacy `whitelisted` field is empty in new exports. A subnet row supplies no
network-wide policy verdict.

Generic `selective_availability` results preserve each attempt. A
`selective_availability_summary` result distinguishes available, selective,
unavailable, mixed and inconclusive observations. Selectivity requires repeated
complete successes in at least two independent declared groups and repeated
transport failures in at least two independent comparison groups. Two targets
with the same infrastructure group or the same known destination ASN count as
shared infrastructure. Empty controls and a single failed provider leave the
contrast inconclusive. The summary describes
the measured path; it does not identify the provider's intent or establish
remote endpoint health. Catalog source and verification dates are maintenance
evidence, not a current health guarantee.

History and exports reuse the existing result storage. Network-scope revocation
changes both the report and stored matrix aggregate to `matrix_inconclusive`,
while it preserves individual measurements. The UI also rejects conclusions
from partial or missing reports. Export redaction removes user hostnames and
source URLs while it keeps stage states, dates, catalog identifiers and byte
counts. The UI displays the provenance locally.

## Scan pipeline

```
ScanRequest
  → candidate planning      ripdpi-diagnostics-candidates   (TCP + QUIC lanes)
  → probe execution         ripdpi-diagnostics-probes, per protocol
  → result classification   ripdpi-diagnostics-classification (observations → verdict)
  → winner selection        ripdpi-diagnostics-runner        (confidence + coverage)
  → ScanReport              ripdpi-diagnostics-contracts wire types
```

The `ripdpi-monitor-engine` crate hosts the scan **session** and execution
loop; `ripdpi-android-diagnostics-adapter` bridges it to
`NetworkDiagnostics.kt` over JNI ([`JNI_CONTRACT.md`](JNI_CONTRACT.md)).

---

## Probe & candidate registration flow

Diagnostics has **no central registry and no `linkme` distributed slice**.
Registration is decentralized across four independent, hand-maintained
mechanisms. Adding a probe touches the relevant one(s) directly; nothing is
discovered at link time.

### 1. Scan stage runners — the execution loop

The production scan loop is owned by `ripdpi-monitor-engine`. A scan is a
sequence of **stages**; each stage is one `ExecutionStageRunner`
(`engine/runtime/stage.rs` — `id() -> ExecutionStageId`, `phase()`,
`total_steps()`, `run()` / `run_collecting()`).

Stage runners are registered through a **descriptor/factory platform** —
`PROBE_STAGE_REGISTRATIONS` in
`ripdpi-monitor-engine/src/engine/runners/registry.rs`. Each connectivity
stage is one `ProbeStageRegistration` row carrying the descriptor metadata
inline (`probe_type`, `probe_id`, `runner_name`, `label`), the engine-side
scheduling metadata (`ExecutionStageId`, optional `ProbeTaskFamily`
selector), and a runner factory:

```rust
ProbeStageRegistration {
    probe_type: "dns_integrity",
    probe_id: "dns_integrity_probe",
    stage_id: ExecutionStageId::Dns,
    task_family_selector: Some(ProbeTaskFamily::Dns),
    runner_name: "DnsRunner",
    label: "DNS integrity",
    make_runner: || Box::new(DnsRunner),
},
```

The descriptor fields are inlined here rather than imported from
`ripdpi-diagnostics-probes` because monitor-engine deliberately does not
depend on a concrete diagnostics lane crate — the lane-adapter is the seam,
enforced by `scripts/ci/check_native_architecture_contracts.py`. Drift
between this table and the `PROBE_DESCRIPTORS` /
`SCHEDULED_PROBE_INVENTORY` tables in `ripdpi-diagnostics-probes` is covered
transitively: the frozen `(runner, phase, artifact_source)` table in
`engine/runners/parity.rs` pins each runner's `probe_type`
(`ARTIFACT_SOURCE`), and the probes crate's drift tests pin descriptors to
its inventory.

`execution_coordinator()` in `engine/runners/mod.rs` iterates the registry to
build the connectivity portion of the runners vector, then appends the 5
strategy runners (`StrategyDnsBaselineRunner`, `StrategyTcpRunner`,
`StrategyQuicRunner`, `StrategyRecommendationRunner`,
`StrategyConnectionConcurrencyRunner`) — those are
intentionally **not** registered because they are hand-composed strategy-stage
runners rather than `Probe`-trait connectivity registrations. Only the TCP and
QUIC runners consume `StrategyCandidateSpec` inputs and take a
`CandidateRuntimeLauncher`; the DNS baseline, recommendation, and connection-
concurrency runners are unit structs. `connectivity_stage_order()`
in `engine/plan.rs` derives `stage_order` from the same registry: it filters
for always-on entries first (today only `Environment`), then either iterates
the user-supplied `probe_tasks` (deduplicated) or the registration order for
the default scan. The engine-side drift tests in
`engine/runners/registry.rs` pin the registry to a frozen canonical
sequence. Adding a connectivity probe is now a one-line addition to
`PROBE_STAGE_REGISTRATIONS`; the central runner vector and the
`connectivity_stage_order` family `match` are gone.

`ExecutionCoordinator` (`engine/runtime/coordinator.rs`) keys the runners by
`ExecutionStageId` into a `BTreeMap` and walks `plan.stage_order`. The DNS /
TCP / QUIC connectivity stages run **concurrently** in a `std::thread::scope`
when the plan marks them parallel — that concurrency is part of the engine's
fixed scheduling and is **not** a per-probe knob. The connectivity runners
(`DnsRunner` … `ThroughputRunner`) are generated by the
`impl_connectivity_runner!` macro in `engine/runners/connectivity.rs`,
which binds a runner type to a `ConnectivityProbeFamily` and an
`ExecutionStageId`.

> The `ExecutionCoordinator` / `ProbeFamilyRunner` pair in
> `ripdpi-diagnostics-runner/src/domain.rs` is a **separate, narrower
> lane-registration contract** used inside the runner crate. The production
> scan loop is the monitor-engine `ExecutionStageRunner` coordinator above.

### 2. Lane adapters — the probe-crate wiring seam

`ripdpi-monitor-lane-adapter` is the seam between the `ripdpi-diagnostics-*`
probe crates and the engine. Its `adapters` module re-exports each probe crate
behind an engine-compatible function surface (`candidates`, `http`, `tls`,
`telegram`, `transport`, `connectivity`, `strategy`, `blockpage_fingerprints`,
`cdn_ech`, `classification`, `observations`). The engine calls these functions
through `ripdpi-monitor-engine/src/probes.rs`; the module declarations are the
wiring inventory.

### 3. Concrete probes — the `Probe` trait

`ripdpi-diagnostics-probes` defines the narrow per-probe contract — the
`Probe` trait (`src/lib.rs`):

```rust
pub trait Probe {
    fn id(&self) -> &'static str;          // stable, golden/telemetry contract
    fn family(&self) -> ProbeTaskFamily;
    fn run(&self, ctx: &ProbeContext) -> ProbeOutcome;
}
```

A probe is stateless: it captures its parameters at construction and the
runner invokes `run()` once per tick with a `ProbeContext` (the *active*
network scope / resolver / relay / strategy hints — so a probe validates the
user's real path, not a hard-coded baseline). The 17 concrete probe structs
are plain modules re-exported from `src/probes.rs`; each owns a
`pub const <NAME>_PROBE_ID: &str`. The ECH implementation also exports a
driver (`HickoryRustlsEchHandshakeDriver`) alongside the probe structs. The
`compat-facade` feature is still an empty default-on compatibility marker;
root exports are unconditional today.

### 4. Strategy candidates — `StrategyCandidateSpec`

The strategy probe tests an ordered matrix of strategy configurations.
`ripdpi-diagnostics-candidates` plans them: `StrategyCandidateSpec`
(`src/candidates/types.rs`) is a static metadata struct per configuration,
and `build_strategy_probe_suite(suite_id, base)` (`src/candidates/suite.rs`)
returns a `StrategyProbeSuite` (TCP + QUIC candidate `Vec`s) for a named
suite — `quick_v1` (current TCP and QUIC pools, short-circuit on a host-fake
win) or `full_matrix_v1` (the quick pools plus lab/audit-only variants).
Candidate counts are builder- and capability-dependent: TCP Fast Open and IP
fragmentation candidates are added only when the platform probes allow them.
Candidates are a **plan**, not an executor: the spec describes the required
packet-level behaviour and the runtime capabilities it needs; the engine builds
the emitter from it.

An in-path strategy scan can verify the active service with an HTTPS transfer
to each configured control on its authenticated route. Each transfer has
a three-second deadline and a 16 KiB body limit. A nonempty HTTP 200 body must
complete with explicit framing and pass the block-page check. A TLS handshake,
headers, or a first body byte can identify the last proven stage. The verdict
uses the furthest stage that any control reached, so one blocked control
provider (Cloudflare in Russia) cannot hide a path that works. Only a verified
body on the current owned route supports the active `WORKING` verdict.

Reference checks do not depend on one provider. The DNS rewrite check unions
the answers of several DoH providers on fixed IPs (`DohReferenceEndpoint`), and
fails only when none answers. The HTTP/3 and PMTU profiles use `www.google.com`
by default; the `-cloudflare` profile variants keep the Cloudflare control as
an option.

Every control declares a tier in the catalog (`controlTier`): `domestic`
(`domestic-control` pack: ya.ru and vk.com), `global` (proof.ovh.net), or `cdn`
(speed.cloudflare.com). The domain probe reports it as the `controlTier`
detail, and `ComparisonScanCoordinator` reads it:

- Every control failing, domestic included, is `raw_network_general_failure`.
- Domestic controls passing while every foreign control fails is
  `raw_network_international_failure`.
- Selective blocking needs a foreign control that passed; a domestic control
  alone does not prove the path that affected targets use.
- A CDN control failing while the global control passes is reported as
  `raw_controls_cdn_blocked`, not as a broken baseline.

Domestic controls answer without any bypass, so the catalog validator rejects
them in strategy profiles and the in-path transfer check skips them. A control
without a tier counts as foreign, which keeps older reports on their previous
verdicts.

---

## The probe descriptor seam

`ripdpi-diagnostics-probes` now owns the scheduled connectivity descriptor
table. The descriptor-shaped types that exist, by layer:

| Layer | Descriptor-shaped type | Shape |
|-------|------------------------|-------|
| Strategy candidate | `StrategyCandidateSpec` (`ripdpi-diagnostics-candidates`) | A full static descriptor — id, label, family, emitter tier, `requires_fake_ttl` / `requires_tcp_fast_open` / `requires_capabilities`, eligibility, warmup, config. **This is the canonical descriptor pattern in diagnostics.** |
| Concrete connectivity probe | the `Probe` trait + per-probe `*_PROBE_ID` const | Backing contract for each scheduled connectivity stage. |
| Scheduled connectivity stage | `ProbeDescriptor` + `PROBE_DESCRIPTORS` (`ripdpi-diagnostics-probes`) | One static row per scheduled connectivity stage: probe id, family, scheduled `probe_type`, runner name, path-mode requirement, and label. Drift tests pin the table to `SCHEDULED_PROBE_INVENTORY`. |
| Monitor-engine stage runner | `ProbeStageRegistration` (`ripdpi-monitor-engine`) | The runtime scheduler registry. It mirrors descriptor fields without importing the probes crate; parity tests and the probes crate drift tests pin the seam. |

`PROBE_DESCRIPTORS` intentionally covers only the 10 scheduled connectivity
stages. The 5 hand-composed strategy runners remain out of scope because they
do not implement the `Probe`-trait connectivity registration contract; only
the TCP and QUIC runners consume `StrategyCandidateSpec`. For new connectivity
probes, add the backing `Probe`, the scheduled-inventory row, and
the matching `ProbeDescriptor` row. For new strategy candidates, extend
`StrategyCandidateSpec` instead. See [`FEATURE_EXTENSION_GUIDE.md`](FEATURE_EXTENSION_GUIDE.md)
§3, "The probe registration seam".

---

## Raw-path vs in-path requirements

`ScanPathMode` (`ripdpi-diagnostics-contracts/src/types/scan.rs`, serialized
`SCREAMING_SNAKE_CASE`) is carried on both `ScanRequest` and `ScanReport`:

```rust
pub enum ScanPathMode { RawPath, InPath }
```

**Raw-path** (`RAW_PATH`). The diagnostics path **stops the VPN service
before probing** and connects **directly** — there is no TUN device.
The Android coordinator also stops an active proxy runtime. Manual scans follow
`diagnostics_auto_resume_after_raw_scan` (enabled in app defaults); enabling it requests
restoration of the previous runtime, which can fail or be superseded by a user
stop. Strategy scans run isolated temporary candidates and return a manual
recommendation; they do not establish connectivity through the active VPN.
Consequences a probe author must honour:

- `setsockopt(IP_TTL)` and fake-packet techniques work **without** a
  `protect()` callback, because stopping the service unregisters both protect
  mechanisms (see [`AGENTS.md`](../../AGENTS.md) § VPN Socket Protection and
  [`.claude/rules/vpnservice-protect-invariant.md`](../../.claude/rules/vpnservice-protect-invariant.md)).
- A scan can be cancelled mid-flight; partial results are recovered by a
  short grace-period poll after cancellation. Probes must finalize cleanly.
- Strategy candidates gate on runtime capability, not on path mode alone:
  `StrategyCandidateSpec::requires_fake_ttl`, `requires_tcp_fast_open`, and
  `requires_capabilities: &[RuntimeCapability]` declare what the platform
  must support. `enumerate_capable_candidates()` filters a candidate pool
  against a live capability lookup before a winner is promoted — a candidate
  whose capability is unavailable is skipped, never failed.

**In-path** (`IN_PATH`). On Android, admission requires a running RIPDPI
service. VPN mode additionally requires an eligible active route lease from
`DefaultDiagnosticsRuntimeCoordinator`; proxy mode checks the local listener
against the planned endpoint. The in-path route of the scan request carries
either an address and port or an optional `unixPath` (the private VPN
listener); the path never appears in logs or reports. The service stays running. This is scoped
diagnostic evidence, not verification of every application's connectivity. Outbound sockets a probe opens are therefore subject
to the normal `protect()` invariant and the active desync/relay policy.

In both modes a probe **must classify cleanly on non-rooted devices** — the
non-root baseline applies: degrade to an approximate or inconclusive verdict,
never crash. `ProbeVerdict::Inconclusive` exists for exactly this and must
not drive an automatic strategy change. Classification itself consults the
path mode: `classify_probe_outcome(probe_type, path_mode, outcome)`
(`ripdpi-monitor-engine/src/engine/report/outcome_policy.rs`) can map the same
raw outcome to a different diagnosis on `RAW_PATH` vs `IN_PATH`.

---

## Diagnostics, the service lifecycle, and policy memory

### Service lifecycle

A scan is a JNI-handle-scoped session. `NetworkDiagnostics.kt` drives the
boundary — `jniCreate` / `jniStartScan` / `jniPollProgress` / `jniTakeReport`
/ `jniPollPassiveEvents` / `jniCancelScan` / `jniDestroy` — backed by a
`MonitorSession` registered in `ripdpi-android-diagnostics-adapter`'s handle
registry. These seven method names and signatures are the **Kotlin-visible
diagnostics contract** and are immutable without a coordinated JNI change.

The session reaches the host VPN service only through the
`MonitorPlatformBridge` trait (`ripdpi-monitor-engine/src/platform.rs`):

- `drain_passive_events()` — surfaces **passive** telemetry from the live
  proxy/VPN session into the scan report, so a running service contributes
  evidence without a dedicated active probe.
- `clear_passive_events()` — resets that buffer at scan start.
- `scoped_log_level()` — raises log verbosity for the scan's scope only.

The default `NoopMonitorPlatformBridge` does nothing; the Android
implementation binds these to the live service. Path mode and the lifecycle
interact directly: a **raw-path** scan stops the `VpnService` before probing,
and a DNS-corrected re-probe waits for the service to resume before its
second pass; an **in-path** scan leaves the service running. A VPN halt
mid-stage marks that stage `FAILED` (the home composite run sequences nine
stages and a failed audit stage skips the rest — see
[`RUNTIME_MODES.md`](RUNTIME_MODES.md) §3).

Process death is always possible (LMK `SIGKILL`, no Drop) — diagnostics state
that must survive a kill is persisted by Kotlin, not held only in the native
session. See [`.claude/rules/android-vpn-lifecycle.md`](../../.claude/rules/android-vpn-lifecycle.md).

### Policy memory

A scan verdict feeds the **per-network policy cache**. Results are persisted by `:core:diagnostics-data` and keyed by a **SHA-256 network fingerprint hash**, never a raw `BSSID` / `SSID` / carrier name (see [`.claude/rules/network-fingerprint-privacy.md`](../../.claude/rules/network-fingerprint-privacy.md)). Diagnostics is the *producer* of these entries; the runtime is the *consumer*. The producer side must keep its persisted artifacts inside the privacy bounds above; that declaration is load-bearing for the Play Store Data Safety surface.

The `RememberedNetworkPolicyStore` gives each remembered policy a status of `observed`, `validated` or `suppressed`. Only probe evidence validates a policy: ordinary sessions write no policy, and `manual_session` rows are never replayed. A validated policy replays for at most 7 days after its probe (`RememberedNetworkPolicyMaxValidatedAgeMs`); session traffic never extends that, and after it automatic probing measures the network again. Two consecutive failures of a validated policy suppress it until a probe validates it again; `suppressedUntil` is neither written nor read. A replay lays only the measured TCP and QUIC lanes, plus DNS and concurrency, over the current settings; a policy with no measured lane is not replayed. A fresh scan result outranks a remembered policy exactly when finalization persists its strategy as a new policy. A Home audit applies its result, and a strategy test applies a candidate, only when the session was measured on the current network (`isMeasuredOn`).

---

## Crate layering

| Role | Crates |
|------|--------|
| **Contract** (L2) | `ripdpi-diagnostics-contracts` — `ScanRequest`/`ScanReport`/progress wire types, `ScanPathMode`, `DIAGNOSTICS_ENGINE_SCHEMA_VERSION` |
| **Probe primitives** | `ripdpi-diagnostics-transport` — TCP-connect / TTL / WS-TLS |
| **Per-protocol probes** | `ripdpi-diagnostics-{tls, http, dns, fat-header, telegram}` |
| **Candidate planning** | `ripdpi-diagnostics-candidates` — `StrategyCandidateSpec` enumeration |
| **Classification** | `ripdpi-diagnostics-classification` — probe observations → verdict |
| **Probe-task execution** | `ripdpi-diagnostics-probes` — the `Probe` trait + concrete probe tasks |
| **Scan runner** | `ripdpi-diagnostics-runner` — connectivity / strategy / domain scans, budget, winner selection |
| **Monitor engine** | `ripdpi-monitor-engine` — the active-scan engine (sessions, the `ExecutionStageRunner` loop) |
| **Monitor adapters** | `ripdpi-monitor-lane-adapter` (probe wiring), `ripdpi-monitor-proxy-runtime` (↔ passive proxy-runtime telemetry) |

All of the above are JNI-free; `ripdpi-android-diagnostics-adapter` (L8) is the
only JNI surface. Dependencies point inward — probe crates depend on contracts
and transport, never on the runner or the monitor engine.

## Wire contract & golden discipline

`DIAGNOSTICS_ENGINE_SCHEMA_VERSION` in
`native/rust/crates/diagnostics/ripdpi-diagnostics-contracts/src/wire.rs` versions the
`ScanRequest`/`ScanReport`/progress payloads. New fields need compatibility
defaults. Optional additive fields can preserve the current schema version when
old payloads and omitted-field output remain compatible. Breaking shape changes
require a schema bump and an authorized golden update, as defined in the owning
[`ripdpi-diagnostics-contracts` README](../../native/rust/crates/diagnostics/ripdpi-diagnostics-contracts/README.md).
The JVM `DiagnosticsContractGovernanceTest` checks the shared contract. See
[`CONFIG_CONTRACTS.md`](CONFIG_CONTRACTS.md) §9 and
[`.claude/rules/golden-bless-discipline.md`](../../.claude/rules/golden-bless-discipline.md).

## Transfer progress and stopping points

The existing throughput stage counts decoded HTTP body bytes. It records the
expected body size when the response declares it, first and last body progress,
elapsed time, and the observed stop reason. Response completion and completion
of the measurement window are separate facts. A stop reason is not proof of a
provider restriction.

The optional `transferProgress` field carries live measurements. Final probe
details contain version 1 `transferEvidence`, with at most 10 runs and 64 samples
per run. Both fields are absent from old reports. Kotlin validates counters,
timing, completion flags, and stop reasons before display. JSON, CSV, and text
exports preserve validated numeric evidence without response bodies. If network
continuity is lost, `transferNetworkScope=unverified` accompanies the original
measurements in history and exports.

The Android TCP16 tools record body bytes for downloads and normalized HTTP/1
header bytes for HEAD request trains. Each attempt reports send and receive time
separately. An eligible threshold interruption triggers one fresh target retry.
The independent HTTPS control requests 32 KiB from
`https://speed.cloudflare.com/__down?bytes=32768`. It checks the response
status, content encoding, byte count, end of stream and distinct peer address.
The comparison requires a stable network scope. It describes whether the
observed interruption recurred. It does not identify a filtering policy.

## Unified connection stage scale

The Kotlin diagnostics layer projects existing probe evidence into DNS, TCP,
proxy negotiation, TLS, HTTP headers, first body byte, body transfer and QUIC
response stages. A lane represents one attempt or protocol branch. TLS profiles,
plaintext HTTP, service branches and repeated transfers remain separate.

The scale distinguishes completed stages, observed responses, partial data,
failures, interruption and missing evidence. HTTP error status codes still prove
that response headers arrived. QUIC Initial evidence does not prove a complete
handshake or HTTP/3. A configured IP does not prove DNS resolution. Unknown
measurements have no invented duration, and elapsed time is distinct from stage
duration. The same projection supplies current results, history, live transfer
presentation and bounded text exports. Existing JSON/CSV evidence and native
wire contracts remain unchanged.

## Extended DNS response semantics

DNS address comparisons and DNS response facts have separate contracts. Optional
`udpResponse` and `encryptedResponse` fields on `DnsObservationFact` contain
`DnsResponseSemantics`. The same data is stored in probe details under
`udpDnsResponse` and `encryptedDnsResponse` for current and historical UI.
`encryptedResponse` describes the selected usable oracle attempt, or the primary
attempt when all address comparisons are unusable. It is not an aggregate of
every fallback attempt. Existing resolver details identify that scope.
Old reports omit these fields and show that metadata was not collected.

The response facts distinguish address answers, NODATA, NXDOMAIN, SERVFAIL,
REFUSED, other RCODEs, truncation, malformed data, timeout and transport failure.
The query type is explicit; current scan targets still use A queries. Response
identity and question validation must succeed before response metadata is trusted.
The metadata preserves a bounded CNAME target chain, address TTL range, SOA
negative TTL, header flags and numeric Extended DNS Error codes. It stores no
raw DNS packets or EDE free text. AD reports a resolver flag; the app does not
claim local DNSSEC validation. EDE describes the resolver's claim.

A negative response is not a transport failure. Resolver differences, TTL values,
AD, EDE and timing do not independently establish a provider restriction.
List-only DNS tools retain explicit missing response metadata and use conservative
comparison verdicts. Strict runtime DNS resolution remains separate from
semantic diagnostic parsing.

The evidence survives existing JSON storage without a Room migration. The archive
canonicalizes nested detail JSON and observation metadata, redacts CNAME targets
and retains bounded numeric EDE codes. Text summaries emit only codes, counts,
flags and numeric timing data. Protocol meanings follow
[RFC 2308](https://www.rfc-editor.org/rfc/rfc2308.html) and
[RFC 8914](https://www.rfc-editor.org/rfc/rfc8914.html).

Kotlin binary DoH requests use transaction ID zero and check the DNS response
question and ID. The UDP payload-size probe fills the request with private-use
EDNS option 65001. RFC 7830 padding is reserved for encrypted DNS.

### JSON DoH resolver survey

The `doh_json_survey` stage queries each distinct scan DNS target domain once per
resolver in the shared Google, Cloudflare and AdGuard JSON panel. Requests run
sequentially through the scan's direct or proxied transport with verified TLS and a
JSON `Accept` header; the domain is sent only as an encoded query value. Each
resolver keeps its own status, round-trip time and answer address. The result is
healthy only when at least one resolver returned an address. An interrupted or
cancelled survey stops starting requests and stays inconclusive. The Kotlin planner
adds one `DOH_JSON_SURVEY` task per domain, and local-network admission drops it with
its denied DNS target. A scan without DNS targets sends no JSON DoH requests.

A usable JSON address must answer the requested name and record type, either
directly or through a valid CNAME chain. Malformed records and truncated
responses do not establish success. DNS evidence keeps NODATA, NXDOMAIN and
server response codes separate from JSON syntax and transport failures.
Negative responses and transport failures alone do not establish blocking.
Connectivity analytics retains unknown results instead of marking them healthy.
This JSON GET survey does not implement the binary RFC 8484 exchange used by
the encrypted DNS resolver.

## Local device and default-data SIM context

`DiagnosticContextModel.localNetwork` contains optional, identifier-free local
observations. `AndroidLocalNetworkContextCollector` captures them for Wi-Fi,
VPN, cellular and no-network states. Device settings and the default-data SIM
are separate scopes; they do not establish the route used by a scan.

Device evidence includes airplane mode, Data Saver and its exemption, background
restriction, power saving, idle mode, battery optimization exemption and metered
status. SIM evidence uses an explicit default-data subscription and records only
categorical readiness, data enablement/allowance, roaming policy, voice registration and
data state. Subscription IDs remain transient. A changed selection invalidates
all SIM facts in that capture. Missing permissions, unsupported APIs and platform
errors remain distinct from disabled settings.

`localConstraintCodes()` derives conditions to inspect, not a diagnosis of the
provider. Roaming policy only raises a condition when roaming is observed. Data
Saver applies to background metered traffic; an exemption is not a restriction.
Voice registration does not establish packet-data availability.
No evidence here establishes account balance, exhausted allowance, registration
policy or a provider allowlist. The UI explains those limits in all ten locales.

Contexts keep this evidence through existing snapshot JSON. Null optional fields
are omitted even when default encoding is enabled, so old reports and fixtures
retain their shape. JSON and text export use fixed enums and a bounded timestamp;
no phone number, IMSI, ICCID, IMEI, APN or subscription identifier is stored.
Android API permission and availability contracts are documented in the
[TelephonyManager reference](https://developer.android.com/reference/android/telephony/TelephonyManager),
[SubscriptionManager reference](https://developer.android.com/reference/android/telephony/SubscriptionManager)
and [ConnectivityManager reference](https://developer.android.com/reference/android/net/ConnectivityManager).

## Adding a probe

See [`FEATURE_EXTENSION_GUIDE.md`](FEATURE_EXTENSION_GUIDE.md) §3 — add the
probe to the matching `ripdpi-diagnostics-*` crate, register it in the
appropriate seam from the *registration flow* above (a stage runner, a lane
adapter, a `Probe` impl, or a `StrategyCandidateSpec`), bump the schema
version if the wire shape changes, and update the contract goldens under
human supervision. The `diagnostics-system` skill owns the deeper
`ScanRequest`/`ProbeTask` detail.

---

## Cross-references

| Topic | Source |
|-------|--------|
| Whole-app architecture | [`ARCHITECTURE.md`](ARCHITECTURE.md) |
| Crate taxonomy & dependency direction | [`NATIVE_RUST.md`](NATIVE_RUST.md) |
| Raw-path vs in-path scans, home composite run | [`RUNTIME_MODES.md`](RUNTIME_MODES.md) §3 |
| Kotlin/Rust boundary, handle lifecycle | [`JNI_CONTRACT.md`](JNI_CONTRACT.md) |
| Adding a diagnostics probe | [`FEATURE_EXTENSION_GUIDE.md`](FEATURE_EXTENSION_GUIDE.md) §3 |
| Network fingerprint privacy bounds | [`.claude/rules/network-fingerprint-privacy.md`](../../.claude/rules/network-fingerprint-privacy.md) |
| VPN service lifecycle invariants | [`.claude/rules/android-vpn-lifecycle.md`](../../.claude/rules/android-vpn-lifecycle.md) |
| Diagnostics surface, candidates, home audit | [`AGENTS.md`](../../AGENTS.md) |


## Separate IP destination probes

The opt-in `ip-family-connectivity` profile runs three independent TCP control probes: IPv4, IPv6 and NAT64. Full analysis includes this raw-path stage; quick analysis does not. Other profiles do not acquire the new stage without `ipFamilyProbe` configuration.

The IPv4 and IPv6 controls use the paired numeric addresses of the same resolver service. No hostname or other-family fallback can hide a failed family. These results describe TCP availability to that control, not general Internet, TLS or HTTP availability. An IPv4 socket can be supplied by CLAT on IPv6 access.

NAT64 discovery sends a query-bound AAAA request for `ipv4only.arpa` to captured network DNS servers. It does not use a public fallback. The parser supports RFC 6052 prefix lengths /32, /40, /48, /56, /64 and /96; it rejects malformed, ambiguous and IPv4-mapped discovery. Distinct valid prefixes retain response order within a bounded attempt budget. The probe synthesizes the reference IPv4 endpoint and tests TCP through each permitted prefix. Discovery sentinel addresses are never connection targets. Discovery alone is not translation reachability. Discovery uses at most half of the family budget, and each resolver gets a fair share of it. A resolver fault (SERVFAIL, REFUSED, truncation, mismatch or timeout) moves to the next resolver; a clean NODATA or NXDOMAIN answer means no prefix. The Well-Known Prefix is never combined with a non-global IPv4 address (RFC 6052 section 3.1). `attemptCount` counts TCP attempts; `discoveryAttemptCount` counts DNS64 queries.

Each `ip_family` result carries bounded typed JSON in `ipFamilyEvidence`. Current and historical views use the same parser. Legacy or invalid metadata remains unknown. Redacted archives remove destination addresses, prefixes and unknown text while preserving status, stage, prefix length, duration and counts. Network epoch invalidation changes these results to inconclusive and marks their evidence unverified. No failure alone proves provider interference.

References: [RFC 7050](https://www.rfc-editor.org/rfc/rfc7050.html), [RFC 6052](https://www.rfc-editor.org/rfc/rfc6052.html), [control addresses](https://developers.cloudflare.com/1.1.1.1/ip-addresses/).


### Real HTTP/3 measurements

The manual `http3-connectivity` profile and the raw-path stage of full analysis run a real HTTP/3 GET. The probe uses a protected UDP socket, QUIC with certificate and hostname verification, ALPN `h3`, and decoded HTTP/3 response headers. A QUIC Initial response remains separate `quic_reachability` evidence and cannot prove HTTP/3 support.

The probe uses one absolute deadline, at most four resolved peers, a bounded header section and a configurable body cap. It does not follow redirects or fall back to HTTP/2 or TCP. The current transport supports the raw path. An in-path request returns `UNSUPPORTED` and does not open a direct connection. Automatic and background scans cannot start this profile.

Each `http3` result has bounded `http3Evidence`. It records DNS, QUIC/TLS, request, headers, first body byte and body completion separately. Valid HTTP error responses still prove HTTP/3, but are not healthy endpoint results. A body limit or timeout after headers preserves protocol evidence and reports an incomplete transfer. The UI and connection scale use the same validated evidence for current and historical results. TCP and proxy stages are not applicable.

Response bodies, header values and raw errors are not stored. Redacted exports remove the peer address and unknown evidence fields. A network scope change preserves observed protocol facts, marks them unverified and revokes the healthy outcome. Legacy reports without this evidence remain readable and do not acquire an HTTP/3 success claim.


### Active packet-size and PMTU measurements

The manual `pmtu-connectivity` profile and the full-analysis `pmtu` stage run
QUIC DPLPMTUD for IPv4 and IPv6 separately. Quick and background scans exclude
this profile. The target is visible in the bundled catalog. The probe uses a
protected direct UDP socket with fragmentation prevented, certificate and
hostname validation, and `h3` ALPN. It does not need root.

Each `pmtuEvidence` record reports outbound UDP payload bytes from the device
to the selected peer. Returning ACKs do not measure reverse-path PMTU. The lower bound
comes from Quinn's ACK-confirmed MTU growth above its initial 1200-byte setting.
That setting alone is not a measurement. The configured ceiling and completed
observation window do not prove an exact PMTU or completed search. The peer can
also limit the search; its UDP limit is not exposed by the public Quinn API.
A QUIC failure is inconclusive. Lost discovery probes are expected during a
size search and do not prove provider filtering or a path black hole.

Cancellation and deadlines preserve observed facts. Network-scope invalidation
removes their authority for the current network, including persisted rows.
Redacted export removes peer addresses and unknown nested evidence fields.
Interface MTU remains a separate Android snapshot value. The active probe does
not change VPN MTU or transport settings.

The diagnosis derives a minimum outbound IP packet size only from validated,
completed ACK-confirmed evidence in the current network scope: UDP payload plus
28 bytes for IPv4 or 48 bytes for IPv6. Optional IP headers can only increase
the actual packet size. This is a lower bound, not exact PMTU or a VPN MTU
recommendation. Partial and failed searches give no numeric advice. Revoked
network scope labels retained payload facts as historical and removes the
derived current-network bound. The UI never changes the configured MTU.

### TLS hop comparison

In single-address mode the manual `tls-hop-comparison` profile probes one endpoint that the user enters (port 443) with a control SNI and a test SNI. The catalog bundles no target. The `tls_hop_comparison` stage runs only on the direct RAW_PATH network: it completes each TCP handshake at the default TTL on a fresh protected socket, sets the outbound TTL to k, sends one ClientHello, and records the first reaction. A proxy path, a failed protect, or a failed TTL or linger setter gives an `unsupported` row, not an error. It does not need root and collects no router addresses.

The row's `tlsHopEvidence` detail holds the verdict, the hop interval, the path length, the limits, and attempt counts. The interval is an observation, not an identified device. The `tlsHopLocal` detail holds the SNIs and per-attempt timings for local history; redacted export drops it. Cancellation keeps the attempts and claims no interval. A new local address during the run, or network-scope invalidation afterwards, withdraws the interval and adds the `network_changed` limit.

### Delayed TLS fallback measurement

Open the TLS comparison in Diagnostics → Tools. Enter an IP address, port and
certificate name. Start the measurement to run two fresh rounds on the
same mobile, Wi-Fi or Ethernet network. Each round has a three-second deadline.
The first opens one connection. The second opens a backup after 250 ms if the
primary handshake is still pending. The first verified handshake wins. The
tool closes the remaining socket. A peer alert that ends the primary before
the delay does not start a backup.

The report counts TLS bytes read and written at the socket, including bytes on
the losing connection. It excludes TCP/IP headers and retransmissions. The time
difference compares the two observed rounds when both succeed. A fast second
round can finish earlier even when it never starts a backup. The comparison
does not send application data or change the runtime retry policy.

### Two TLS addresses and two names

The same manual profile accepts an optional `secondIp`. In this mode both endpoints must be distinct IP literals. The runner opens four fresh connections on TCP port 443 on the selected direct network. On each address it tries the control name, then the test name, and verifies the TLS peer for that name. It does not send HTTP requests.

The `tlsMatrixEvidence` detail stores the four cell outcomes in that order. A pair of successes with two failures along one axis can indicate an address or name pattern. A TCP connection failure happens before SNI and cannot support a name pattern. Certificate failures, missing cells and changes to network scope prevent a pattern claim. A server configuration difference can explain the same observations. The separate `tlsMatrixLocal` detail holds the IP addresses and DNS names for local history. Redacted exports omit this detail.

### QUIC version matrix

The manual `quic-version-matrix` profile probes one endpoint that the user enters (UDP port 443, with an optional connect IP) with a control SNI and a test SNI. The catalog bundles no target. The `quic_version_matrix` stage runs only on the direct RAW_PATH network. It sends v1 and v2 Initials built by `ripdpi-packets` in a recorded order that alternates versions, two repetitions per cell, each cell on a fresh protected socket. Replies are classified by the DIA-07 validator into valid Initial, Version Negotiation only, other, or timeout. A same-socket residual cell (test SNI, then control SNI) runs only when the user enables it.

The stage emits one row per version (`quic_version_v1`, `quic_version_v2`), one `quic_version_comparison` row, and a `quic_version_residual` row when enabled; a proxy path, a protect failure, a DNS failure, or cancellation before start yields a single `quic_version_matrix` row instead. Each row carries `quicVersionEvidence` with the status, cells by role and stage, the stop reason, and the limits `initial_stage_only` and `local_port_separation_only`. It holds no SNI, local port, or timing. A version difference is reported only when the controls on both versions get a valid Initial response. A valid Initial is not endpoint authentication, handshake success, or HTTP/3 success, and no result changes relay or strategy settings. Network-scope invalidation turns every version claim inconclusive and adds `network_changed`.
