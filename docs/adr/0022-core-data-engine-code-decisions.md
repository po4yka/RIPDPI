# ADR 0022: core/data and core/engine code decisions

> Status: Accepted. Decision date: 2026-12-01.

## Context

The structure work for epic `EPC-1796024149053262` split the `core/engine` JNI files and some `core/data` files along layer boundaries. The JNI binding objects keep their fully qualified names in `com.poyka.ripdpi.core`, because Rust looks them up by name. The wrapper classes that own the native handles moved to `com.poyka.ripdpi.core.runtime` and `core.runtime.probe`, and the small JNI files of `libripdpi.so` joined `core/RipDpiNativeLoader.kt`. A comment that moved alone into a new or existing file has no rename source for the comment ratchet, so it cannot stay in the code. These decisions moved out of those comments. The code keeps the behavior. This file keeps the reason.

Paths in the headings are relative to `src/main/kotlin/com/poyka/ripdpi/` of the module that the section names.

## Decisions: core/engine

### core/runtime/RipDpiProxy.kt#RipDpiProxy

`RipDpiProxy` owns at most one native proxy handle. `RipDpiProxyBindings` is the raw JNI contract. `HandleReservation` admits concurrent telemetry and network-snapshot calls. A lifecycle mutation drains those reservations before it retires the handle, so `stopProxy` or `destroy` cannot retire the handle while a read-style call runs, and two read-style calls do not block each other.

`startProxy` runs the blocking native `start` on `Dispatchers.IO`. The return of `start` is the end of the session: `startProxy` then destroys the handle in a `finally` block, so a caller never calls `destroy`. A second concurrent `startProxy` throws `NativeError.AlreadyRunning`. `stopProxy` without a live handle throws `NativeError.NotRunning`. `pollTelemetry` without a live handle returns an idle snapshot. See `docs/architecture/JNI_CONTRACT.md` section 4 (handle lifecycle).

- `startProxy` registers the native readiness listener (ADR 0003) before the blocking `start`. The listener completes the startup signal when the runtime binds, so `awaitReady` does not wait for a poll interval. When the native push is not available (`registerReadinessListener` returns 0), the wrapper polls.
- `startProxy` yields once, so that the caller that started it `UNDISPATCHED` gets control back before the blocking native event loop uses the thread.
- `stopProxy` always sends `stop`. It does not wait for the exclusive section: the handle field is volatile, and the native `stop` is idempotent. `stop` throws only for a destroyed session, so the wrapper ignores that error.
- Before the session is destroyed, the wrapper releases the readiness listener and its native `GlobalRef`. When no push was active, this step does nothing.
- When the handle of a session is retired, the wrapper clears the readiness signal, whatever completed it. A signal that completed with an exception and stayed would make a later `awaitReady` report the failure of a dead session instead of `NotRunning`.
- `stopProxy` runs a non-cancellable exclusive section: it drains the reservations, so the handle does not unwind while a read-style call runs. After the drain starts, caller cancellation cannot stop it, because the native session must still get `stop` so that the blocked `startProxy` can retire the handle. `NotRunning` without a live handle is still reported.
- `pollTelemetry` and `updateNetworkSnapshot` reserve the active handle and run the JNI call outside the exclusive lifetime section, so a telemetry poll and a snapshot update can run at the same time.

### core/runtime/RipDpiRelay.kt#RipDpiRelay

`RipDpiRelay` owns at most one native relay handle; `RipDpiRelayBindings` is the raw JNI contract. Telemetry reservations can overlap. A lifecycle mutation drains them before it clears or destroys the native session. `start` runs the blocking native `start` on `Dispatchers.IO` and destroys the handle in a `finally` block when it returns. `stop` drains telemetry, clears the handle field, and runs `stop` and `destroy`; both are idempotent native calls, so an extra `stop` is safe. A second `start` with a live handle throws `NativeError.AlreadyRunning`. See `docs/architecture/JNI_CONTRACT.md` section 4.

- `start` registers the readiness listener (ADR 0003) before the blocking `start`, so the startup signal completes when the relay binds. Without a native push (return value 0), the wrapper polls.
- The wrapper releases the readiness listener and its `GlobalRef` before it destroys the session, and clears the readiness signal when the handle is retired, for the reason given for `RipDpiProxy`.
- `stop` drains the reservations before it sends the native `stop`. The active `start` still owns the handle and destroys it.
- Telemetry calls reserve the handle and run outside the exclusive section, so polls can overlap.

### core/runtime/RipDpiWarp.kt#RipDpiWarp

`RipDpiWarp` owns at most one native WARP handle; `RipDpiWarpBindings` is the raw JNI contract. Telemetry reservations can overlap; lifecycle mutations drain them. `start` runs the blocking native `start` on `Dispatchers.IO`; the exclusive sections cover only the publication of the handle and the final cleanup. A second `start` with a live handle throws `NativeError.AlreadyRunning`. The caller must register VPN socket protection through `RipDpiWarpNativeBindings.jniRegisterVpnProtect` before `start`. See `docs/architecture/JNI_CONTRACT.md` section 4.

- `start` registers the readiness listener (ADR 0003) before the blocking `start`, so the startup signal completes when the tunnel binds. Without a native push, the wrapper polls.
- The wrapper releases the readiness listener and its `GlobalRef` before it destroys the session.

### core/runtime/RipDpiAmneziaWg.kt#RipDpiAmneziaWg

`RipDpiAmneziaWg` follows `RipDpiWarp`: one native AmneziaWG handle, overlapping telemetry reservations, exclusive sections only for publication and cleanup, `NativeError.AlreadyRunning` for a second `start`, and VPN socket protection through `RipDpiAmneziaWgNativeBindings.jniRegisterVpnProtect` before `start`.

- The readiness listener is registered before the blocking `start`. An authenticated remote handshake completes the startup signal. A local SOCKS bind alone is not readiness. Without a native push, the wrapper polls.
- The wrapper releases the readiness listener and its `GlobalRef` before it destroys the session.

### core/runtime/Tun2SocksTunnel.kt#Tun2SocksTunnel

`Tun2SocksTunnel` owns at most one native tunnel handle; `Tun2SocksBindings` is the raw JNI contract. Read-style stats and telemetry calls run concurrently through `HandleReservation`; lifecycle mutations drain them before they destroy the session. `start` runs `create` and then `start`. When `start` fails, also through cancellation, it runs the same cleanup as `stop`. The cleanup destroys the session after the worker exits; a failed cleanup keeps the handle for another `stop`. A second `start` with a live handle throws `NativeError.AlreadyRunning`; `stop` without a live handle throws `NativeError.NotRunning`. The caller keeps ownership of the TUN descriptor (see `Tun2SocksBindings`, fd ownership, and `docs/architecture/JNI_CONTRACT.md` sections 4 and 9).

- The flow attribution generation token comes from `Tun2SocksBindings.registerFlowAttribution`; it is `0` when no attribution is registered.
- The reserved-session block is the only way for a collaborator to use the opaque native handle. A PCAP start or stop must not race `stop` or `destroy` and attach to a reused or destroyed session.

### core/runtime/probe/NetworkDiagnostics.kt#NetworkDiagnostics

`NetworkDiagnostics` owns one native diagnostics handle; `NetworkDiagnosticsBindings` is the raw JNI contract. The first scan or poll creates the handle (`ensureHandleExclusive`), and the instance uses it until `destroy`, so callers have no create step. Read-style calls use `HandleReservation`, so polls can overlap, and `destroy` drains them before it retires the handle. `destroy` is idempotent; the next call after it creates a new handle. `cancelScan` without a handle does nothing and never creates a handle. See `docs/architecture/JNI_CONTRACT.md` section 4.

### core/runtime/probe/NativeDnsMorphFetcher.kt#NativeDnsMorphFetcher

The fetcher runs the native DNS-Morph client. The native client protects its socket and verifies the bridge signature. Known limit: the native call cannot be cancelled and ends within its 90-second deadline. Add a cancel handle when a caller must stop sooner.

### core/runtime/probe/RipDpiSshHostKeyProbe.kt#RipDpiSshHostKeyProbe

The probe is a blocking key exchange without credentials. The service owns DNS resolution, the permission check, and cancellation.

### core/runtime/probe/ProcessGlobalStrategyEngineBindings.kt#ProcessGlobalStrategyEngineBindings

The Rust Lua strategy engine is process-global, and a per-session handle would need native signature changes. This wrapper is the Kotlin owner of that handle-less API. It serializes the mutating calls (`luaLoadScript`, `luaReloadConfig`, `injectProbeResults`) through one process-global `ReentrantLock`, so they never enter native mutation at the same time, also from different wrapper instances. Listing and validation calls do not take the lock. The lock is a plain JVM lock, not a coroutine `Mutex`, so the non-suspend binding methods take it directly and no `runBlocking` holds an IO thread while it waits.

### core/runtime/probe/ProcessGlobalStrategyEngineBindings.kt#strategyEngineProcessGlobalMutationLock

The lock is reentrant, so it does not detect an accidental nested call the way the earlier coroutine `Mutex` did. Do not nest mutating calls on one thread: the lock would permit the nested call into the native engine and break the serialization.

### core/RipDpiNativeLoader.kt#StrategyEngineNativeBindings

`StrategyEngineNativeBindings` holds the raw JNI symbols of the Lua strategy engine. The native side keeps one process-global engine and script registry, so this class has no lifecycle handle like `RipDpiProxyBindings` or `Tun2SocksBindings`. Production callers use `ProcessGlobalStrategyEngineBindings`.

### core/RipDpiNativeLoader.kt#StrategyEngineBindings

`luaLoadScript` loads the script at `path` inside the absolute `<filesDir>/lua` jail `baseDir`. The jail is seeded first-wins from `baseDir` on the first load; there is no trust on first use. A path that leaves the jail is rejected. The call returns `null` on success or an error string. The listing calls can return `null`, because a contained native panic becomes `null`; callers replace it, so no code assumes a non-null array at the JNI boundary.

### core/RipDpiNativeLoader.kt#GeoDatabaseValidator

The validator checks a complete local geo database and does not change an active runtime. It throws `IllegalArgumentException` when the file at `path` is not in the selected database format.

### core/RipDpiNativeLoader.kt#RipDpiCdnEchNativeBindings

These are the JNI bindings of the process-wide `CdnEchUpdater`:

- `refresh` gets a new ECH config from the DoH primary or the bundled fallback and returns the native JSON status.
- `snapshot` reads the in-memory cache for persistence. It returns `null` when the cache is cold, or else the bytes and the wall-clock fetch time of those bytes.
- `seed` fills the cache from a persisted snapshot at app start, so the TTL window continues after a process restart.

### core/RipDpiNativeLoader.kt#RipDpiSharedPriorsNativeBindings

The Kotlin worker gets a manifest and a priors payload from the release channel and calls `applySharedPriors`. The native side verifies the ed25519 signature of the manifest, parses the NDJSON payload, and writes the prior store into the process-wide registry. It returns a JSON status with the applied counts or the rejection error, which the worker logs.

### core/RipDpiNativeLoader.kt#RuntimeReadinessListener

The native runtime calls `onRuntimeReady()` through JNI when it becomes ready, so the wrappers do not wait for a 50 ms telemetry poll (ADR 0003). The 50 ms poll in `awaitRuntimeReady` stays as the fallback for builds and backends without a native readiness push. The method name and signature (`onRuntimeReady()V`) are the JNI contract that `JniReadinessCallback` in the native adapters resolves. Do not rename it or change the signature, and keep the consumer R8 rules that stop R8 from removing it.

### core/Tun2SocksTunnel.kt#TunKernelIdentity

The kernel identity is an ephemeral control-plane result. Never persist, serialize, or publish it.

### core/Tun2SocksTunnel.kt#TunKernelIdentityNativeBindings

The read borrows the live TUN descriptor of the caller for one synchronous kernel identity read.

### core/EngineDependencies.kt#XrayDatDir

The value is the absolute path of the geo `.dat` directory that libXray reads at start. It never carries secrets: it is the geoip and geosite asset directory that the service-layer `GeoAssetRepository` writes through `resolveGeoDatabasePaths`.

### core/EngineDependencies.kt#XrayBridgeModule

The module binds the real `XrayNativeBridge` singleton. It is in the `main` source set, so it compiles in both the `xrayLinked` (gomobile) and the `xrayStub` (offline) variants; both define the `XrayNativeBridgeLibXrayImpl(datDir: String)` constructor. It uses `@Provides`, not `@Binds`, because the constructor of the linked variant has an `ffi` default that is not injected. The service-scoped controller gets leases from this process-owned runtime.

## Decisions: core/data/runtime-state

### data/profile/KeystoreEncryptedPreferences.kt#getStringStrict

A stored value that cannot be decrypted throws `UnreadableCredentialException`. An unreadable secret is not an absent secret, so the read does not return `null` for it.

### data/profile/KeystoreEncryptedPreferences.kt#getCredentialString

This read works like `getStringStrict`: a value that cannot be decrypted throws `UnreadableCredentialException`.

### data/profile/KeystoreEncryptedPreferences.kt#putString

The ciphertext, the schema metadata, and the removal of the legacy key are one durable write.

### data/profile/KeystoreEncryptedPreferences.kt#getOrCreateKey

The key size is set to AES-256 to agree with the documented contract; AndroidKeyStore makes 128-bit AES keys when the size is not given. The setting applies only to a new alias: an existing key is used again, so no data is encrypted again and no migration starts.

### data/profile/ProxyGroupPersistence.kt#KeystoreProxyGroupBlobStore

The production `ProxyGroupBlobStore` seals the group blob with AES-256-GCM through `KeystoreEncryptedPreferences`, the same primitive that the WARP and AmneziaWG credential stores use. The sealed blob is under `SealedGroupsKey` in `proxy_group_cache`. An install from before encryption can still hold the plaintext blob under `GroupsKey`; the first read migrates it and erases the plaintext.

### data/profile/ProxyGroupPersistence.kt#KeystoreProxyGroupBlobStore.read

Unreadable sealed reserves are not an empty catalogue. The store never revives obsolete plaintext after authentication or decoding fails.

### data/profile/ProxyGroupPersistence.kt#GroupsKey

`GroupsKey` is the legacy plaintext key. The store reads and migrates it only, and never writes it again.

### data/profile/ProxyGroupPersistence.kt#SealedGroupsKey

`SealedGroupsKey` holds the AES-256-GCM ciphertext of the group blob, which includes the members and the subscription token.

## Revisit trigger

Revisit an entry when its code changes. Delete the entry when the code it describes is removed.
