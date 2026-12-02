package com.poyka.ripdpi.core

import androidx.annotation.Keep
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.dns.LocalNetworkHostResolver
import com.poyka.ripdpi.data.network.NativeNetworkSnapshot
import com.poyka.ripdpi.serialization.RipDpiJson
import kotlinx.serialization.Serializable
import javax.inject.Inject

interface RipDpiProxyRuntime {
    suspend fun startProxy(preferences: RipDpiProxyPreferences): Int

    suspend fun awaitReady(timeoutMillis: Long = defaultProxyReadyTimeoutMs)

    suspend fun stopProxy()

    suspend fun pollTelemetry(): NativeRuntimeSnapshot

    suspend fun pollForwardingEvidence(): ProxyForwardingEvidence = ProxyForwardingEvidence.Empty

    suspend fun updateNetworkSnapshot(snapshot: NativeNetworkSnapshot)
}

internal const val defaultProxyReadyTimeoutMs = 5_000L
private val geoDatabaseVersionsJson = RipDpiJson

/**
 * Thin JNI binding surface over the embedded SOCKS-proxy native session in
 * `libripdpi.so` (Rust crate `ripdpi-android`, delegating to
 * `ripdpi-android-proxy-adapter`). Each method maps 1:1 onto an `external` JNI
 * function; the interface exists so the lifecycle can be faked in unit tests.
 *
 * ## Handle lifecycle and ordering
 * One session is driven through [create] -> [start] -> [stop] -> [destroy], in
 * that order. [create] returns an opaque non-zero `Long` handle — a key into a
 * native registry, never a raw pointer — or `0` when session creation fails.
 * Every later call takes that handle; once [destroy] returns the handle is
 * retired and must never be reused.
 *
 * - [create] parses the config JSON, opens the loopback listener and registers
 *   an `Idle` session.
 * - [start] transitions `Idle -> Running` and then **blocks for the whole
 *   proxy lifetime**, returning `0` on a clean shutdown or a positive `errno`
 *   on failure. Always invoke it on a background dispatcher.
 * - [stop] signals the blocked [start] to unwind; it returns immediately.
 * - [destroy] retires the session and must run only after [start] has returned.
 *
 * ## Idempotency
 * [stop] is idempotent: on a `Running` session it signals shutdown; before
 * [start] (or after a run ended) it latches the request, and the next [start]
 * returns `0` without running. A [start] that fails to open its listener
 * clears the latch. [stop] throws `IllegalStateException` only for a destroyed
 * session. [destroy] throws `IllegalStateException` if the session is still
 * `Running`. A failed [create] returns `0` rather than throwing for the null
 * handle, but malformed config still throws `IllegalArgumentException`.
 *
 * ## fd ownership
 * The proxy adopts no externally supplied file descriptors: it binds and owns
 * its own loopback listener socket and closes it during shutdown. Outbound
 * sockets opened by the native runtime are kept off the VPN tunnel via the
 * [RipDpiProxyNativeBindings.jniRegisterVpnProtect] callback — see the
 * `vpnservice-protect-invariant` rule.
 *
 * ## Error mapping
 * Native failures surface as Java exceptions thrown inside the JNI frame and
 * observed on return: `IllegalArgumentException` (bad handle or config),
 * `IllegalStateException` (wrong lifecycle state), `IOException` (listener or
 * socket failure) and `RuntimeException` (serialization failure or a contained
 * Rust panic). [start] additionally encodes failure as a positive `errno`
 * return value.
 *
 * ## Blocking
 * Only [start] blocks (for the proxy's entire run). [create], [stop],
 * [destroy], [pollTelemetry] and [updateNetworkSnapshot] are non-blocking; they
 * still run off the main thread because they cross JNI.
 *
 * See `docs/architecture/JNI_CONTRACT.md` §4 (handle lifecycle), §6 (panic
 * containment), §7 (error mapping) and §10 (VpnService.protect callback).
 */
interface RipDpiProxyBindings {
    /** Creates an `Idle` proxy session from [configJson]; returns its handle, or `0` on failure. */
    fun create(configJson: String): Long

    /**
     * Runs the proxy event loop for [handle] and **blocks** until it stops.
     * Returns `0` on a clean shutdown or a positive `errno` on failure.
     */
    fun start(handle: Long): Int

    /**
     * Signals a `Running` session to shut down, or latches the request so the next [start]
     * returns `0` without running. Throws `IllegalStateException` only for a destroyed session.
     */
    fun stop(handle: Long)

    fun pollTelemetry(handle: Long): String?

    /** Retires the session for [handle]; must run only after [start] has returned. */
    fun destroy(handle: Long)

    fun updateNetworkSnapshot(
        handle: Long,
        snapshotJson: String,
    )

    fun geoIpMetadata(
        geoipDbPath: String,
        geositeDbPath: String,
        ip: String,
    ): RipDpiGeoIpMetadata?

    /**
     * Register [listener] to be invoked once when the native runtime becomes
     * ready (ADR 0003); returns a non-zero token when a native readiness push
     * is active, or `0` when unsupported (the wrapper then falls back to
     * telemetry polling). The default returns `0` so test fakes need no
     * override.
     */
    fun registerReadinessListener(
        handle: Long,
        listener: RuntimeReadinessListener,
    ): Long = 0L

    /** Release the readiness listener registered for [handle]; a no-op by default. */
    fun unregisterReadinessListener(handle: Long) {}
}

@Serializable
data class RipDpiGeoIpMetadata(
    val countryCode: String? = null,
    val asn: Int? = null,
    val organization: String? = null,
)

class RipDpiProxyNativeBindings
    @Inject
    constructor(
        private val localNetworkResolver: LocalNetworkHostResolver,
    ) : RipDpiProxyBindings {
        constructor() : this(LocalNetworkHostResolver { emptyArray() })

        @Keep
        fun resolveLocalNetworkHost(host: String): Array<String> = localNetworkResolver.resolveLocalNetworkHost(host)

        companion object {
            init {
                RipDpiNativeLoader.ensureLoaded()
            }

            /**
             * Register a VPN socket protection callback.
             *
             * Stores a JNI `GlobalRef` to the [vpnService] so native code can call
             * `VpnService.protect(fd)` directly, instead of the Unix-domain-socket
             * relay. Must be called **before** any session [create]/[start] so the
             * native runtime can protect outbound sockets the moment it opens them;
             * registering later risks an unprotected socket looping into the TUN
             * (see the `vpnservice-protect-invariant` rule).
             *
             * The held `GlobalRef` is process-global and is released only by
             * [jniUnregisterVpnProtect]; failing to unregister leaks the reference
             * and pins the `VpnService` instance.
             *
             * Returns a generation token identifying this registration. Keep it
             * and pass it to [jniUnregisterVpnProtect] so a stale unregister from
             * a superseded VPN session cannot clear a newer session's callback.
             * A `0` return means registration failed.
             */
            @JvmStatic
            external fun jniRegisterVpnProtect(vpnService: Any): Long

            /**
             * Unregister the VPN socket protection callback and release the
             * `GlobalRef` held since [jniRegisterVpnProtect], passing back the
             * [token] that call returned. The callback is cleared only if the
             * registry slot still carries that generation; a stale token (a
             * superseded session) or a `0` token is a safe no-op. Call when the
             * VPN service stops, after the proxy session has been
             * [stop]ped/[destroy]ed.
             */
            @JvmStatic
            external fun jniUnregisterVpnProtect(token: Long)
        }

        override fun create(configJson: String): Long = jniCreate(configJson)

        override fun start(handle: Long): Int = jniStart(handle)

        override fun stop(handle: Long) {
            jniStop(handle)
        }

        override fun pollTelemetry(handle: Long): String? = jniPollTelemetry(handle)

        override fun destroy(handle: Long) {
            jniDestroy(handle)
        }

        override fun updateNetworkSnapshot(
            handle: Long,
            snapshotJson: String,
        ) {
            jniUpdateNetworkSnapshot(handle, snapshotJson)
        }

        override fun registerReadinessListener(
            handle: Long,
            listener: RuntimeReadinessListener,
        ): Long = jniRegisterReadinessListener(handle, listener)

        override fun unregisterReadinessListener(handle: Long) {
            jniUnregisterReadinessListener(handle)
        }

        override fun geoIpMetadata(
            geoipDbPath: String,
            geositeDbPath: String,
            ip: String,
        ): RipDpiGeoIpMetadata? =
            jniGeoIpMetadata(geoipDbPath, geositeDbPath, ip)
                ?.let { payload ->
                    runCatching {
                        geoDatabaseVersionsJson.decodeFromString<RipDpiGeoIpMetadata>(payload)
                    }.getOrNull()
                }

        private external fun jniCreate(configJson: String): Long

        private external fun jniStart(handle: Long): Int

        private external fun jniStop(handle: Long)

        private external fun jniPollTelemetry(handle: Long): String?

        private external fun jniDestroy(handle: Long)

        private external fun jniUpdateNetworkSnapshot(
            handle: Long,
            snapshotJson: String,
        )

        private external fun jniRegisterReadinessListener(
            handle: Long,
            listener: Any,
        ): Long

        private external fun jniUnregisterReadinessListener(handle: Long)

        private external fun jniGeoIpMetadata(
            geoipDbPath: String,
            geositeDbPath: String,
            ip: String,
        ): String?
    }

internal interface RipDpiProxyForwardingEvidenceBindings {
    fun pollForwardingEvidence(handle: Long): String?
}

internal object RipDpiProxyNativeForwardingEvidenceBindings : RipDpiProxyForwardingEvidenceBindings {
    init {
        RipDpiNativeLoader.ensureLoaded()
    }

    override fun pollForwardingEvidence(handle: Long): String? = jniPollForwardingEvidence(handle)

    private external fun jniPollForwardingEvidence(handle: Long): String?
}
