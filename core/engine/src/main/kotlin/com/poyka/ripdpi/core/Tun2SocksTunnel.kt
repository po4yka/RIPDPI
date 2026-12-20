package com.poyka.ripdpi.core

import com.poyka.ripdpi.core.codec.PacketBackendWire
import com.poyka.ripdpi.core.codec.insertWireFields
import com.poyka.ripdpi.core.runtime.Tun2SocksTunnel
import com.poyka.ripdpi.serialization.RipDpiEncodeDefaultsJson
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import javax.inject.Inject

/**
 * Thin JNI binding surface over the tun2socks tunnel native session in
 * `libripdpi-tunnel.so` (Rust crate `ripdpi-tunnel-android`). Each method maps
 * 1:1 onto an `external` JNI function; the interface exists so the lifecycle
 * can be faked in unit tests.
 *
 * ## Handle lifecycle and ordering
 * One session runs through [create] -> [start] -> [stop] -> [destroy], in that
 * order. [create] returns an opaque non-zero `Long` handle (a native registry
 * key, not a pointer) for a session in the `Ready` state, or `0` on failure.
 * [start] adopts the TUN fd and moves `Ready -> Starting -> Running`; [stop]
 * cancels the worker and moves it out of `Running`; [destroy] retires the
 * handle. A readiness timeout moves through native cleanup ownership so the
 * JNI deadline remains bounded. After [destroy] returns the handle is dead and
 * must never be reused.
 *
 * ## Idempotency
 * None of the lifecycle calls are idempotent on the native side. [start] throws
 * `IllegalStateException` unless the session is `Ready`; [stop] throws
 * `IllegalStateException` unless it is `Running`; [destroy] throws while a
 * normally running worker is still owned by the session, but accepts a failed
 * startup whose worker is already owned by the native reaper.
 * [Tun2SocksTunnel] provides the idempotent wrapper by gating on its own handle
 * field.
 *
 * ## fd ownership
 * [start] **dups** the TUN fd it is handed (`adopt_tun_fd`). The caller keeps
 * ownership of the original descriptor — the `VpnService` `ParcelFileDescriptor`
 * — and must close it itself; the native side closes only its own dup, when the
 * tunnel worker exits. Ordinary outbound sockets are protected through the
 * `protectPath` Unix-domain socket; direct-DNS sockets use the separately
 * generation-guarded JNI underlay binder.
 *
 * ## Error mapping
 * Native failures throw Java exceptions from the JNI frame:
 * `IllegalArgumentException` (bad handle, bad config, invalid TUN fd),
 * `IllegalStateException` (wrong lifecycle state), `IOException` (fd adoption
 * or worker-spawn failure). A contained Rust panic in the session lifecycle
 * surfaces as the sentinel return (`0` handle / no-op) rather than crossing the
 * boundary; direct-DNS binder registration instead throws a sanitized
 * `RuntimeException` so the service rolls back the registration group.
 *
 * ## Blocking
 * [start] returns after the worker has completed packet-loop initialization —
 * it does **not** run packet IO on the caller thread. Native startup waits at
 * most five seconds for that readiness barrier. A readiness timeout requests
 * cancellation and transfers the join to a native runtime reaper instead of
 * blocking past the deadline. [stop] cancels a running worker and joins it, so
 * both lifecycle calls belong on the IO dispatcher. [create],
 * [getStats], [getTelemetry] and [destroy] are non-blocking.
 *
 * See `docs/architecture/JNI_CONTRACT.md` §4 (handle lifecycle), §9 (TUN fd
 * ownership) and §6 (panic containment).
 */
interface Tun2SocksBindings {
    /** Creates a `Ready` tunnel session from [configJson]; returns its handle, or `0` on failure. */
    fun create(configJson: String): Long

    /**
     * Starts the native session: validates and **dups** [tunFd], adopts the dup,
     * and spawns the tunnel worker. Returns only after the worker has adopted
     * the fd and initialized the smoltcp packet loop; startup timeout/failure is
     * thrown synchronously. The caller retains ownership of the original
     * [tunFd] and must close it; the native dup is closed by the worker on exit.
     */
    fun start(
        handle: Long,
        tunFd: Int,
    )

    /** Cancels the worker. A stopped worker is safe to stop again. Throws if the bounded wait expires. */
    fun stop(handle: Long)

    fun getStats(handle: Long): LongArray

    fun getForwardingEvidence(handle: Long): String?

    fun getIcmpIngressPackets(handle: Long): Long

    fun getTelemetry(handle: Long): String?

    /** Retires [handle]; a failed-start reaper may still own the cancelled worker and duplicated fd. */
    fun destroy(handle: Long)

    /**
     * Register a per-flow app-attribution bridge and start the native worker that
     * pushes `noteFlow` notifications up to it (see `ripdpi-tunnel-android`
     * `flow_attribution`). [bridge] must expose
     * `noteFlow(int protocol, String localIp, int localPort, String remoteIp, int remotePort, int requestKind)`.
     * Returns a generation token (`0` on failure) threaded back to
     * [unregisterFlowAttribution]. Process-global on the native side, so register
     * once per tunnel session before [start] and release on [stop].
     */
    fun registerFlowAttribution(bridge: Any): Long

    /** Release the flow-attribution bridge registered under [token]; a stale or `0` token is a safe no-op. */
    fun unregisterFlowAttribution(token: Long)
}

object Tun2SocksNativeLoader {
    init {
        System.loadLibrary("ripdpi-tunnel")
    }

    fun ensureLoaded() = Unit
}

/** Control-plane JNI probe for the kernel's unprivileged `SO_BINDTODEVICE` behavior. */
class TunDeviceQualificationNativeBindings
    @Inject
    constructor() {
        fun probeUnprivilegedBindToDevice(): Int {
            Tun2SocksNativeLoader.ensureLoaded()
            return jniProbeUnprivilegedBindToDevice()
        }

        private external fun jniProbeUnprivilegedBindToDevice(): Int
    }

class Tun2SocksNativeBindings
    @Inject
    constructor() : Tun2SocksBindings {
        companion object {
            @JvmStatic
            fun registerDirectDnsSocketBinder(bridge: Any): Long {
                Tun2SocksNativeLoader.ensureLoaded()
                return jniRegisterDirectDnsSocketBinderNative(bridge)
            }

            @JvmStatic
            fun unregisterDirectDnsSocketBinder(token: Long) {
                Tun2SocksNativeLoader.ensureLoaded()
                jniUnregisterDirectDnsSocketBinderNative(token)
            }

            @JvmStatic
            private external fun jniRegisterDirectDnsSocketBinderNative(bridge: Any): Long

            @JvmStatic
            private external fun jniUnregisterDirectDnsSocketBinderNative(token: Long)
        }

        init {
            Tun2SocksNativeLoader.ensureLoaded()
        }

        override fun create(configJson: String): Long = jniCreate(configJson)

        override fun start(
            handle: Long,
            tunFd: Int,
        ) {
            jniStart(handle, tunFd)
        }

        override fun stop(handle: Long) {
            jniStop(handle)
        }

        // A contained native panic marshals to a null jlongArray; coalesce so callers
        // (TunnelStats.fromNative) never see null and NPE. fromNative treats an empty
        // array as all-zero stats.
        override fun getStats(handle: Long): LongArray = jniGetStats(handle) ?: LongArray(0)

        override fun getForwardingEvidence(handle: Long): String? =
            TunForwardingEvidenceNativeBindings.getForwardingEvidence(handle)

        override fun getIcmpIngressPackets(handle: Long): Long = jniGetIcmpIngressPackets(handle)

        override fun getTelemetry(handle: Long): String? = jniGetTelemetry(handle)

        override fun destroy(handle: Long) {
            jniDestroy(handle)
        }

        override fun registerFlowAttribution(bridge: Any): Long = jniRegisterFlowAttribution(bridge)

        override fun unregisterFlowAttribution(token: Long) {
            jniUnregisterFlowAttribution(token)
        }

        private external fun jniCreate(configJson: String): Long

        private external fun jniStart(
            handle: Long,
            tunFd: Int,
        )

        private external fun jniStop(handle: Long)

        private external fun jniGetStats(handle: Long): LongArray?

        private external fun jniGetIcmpIngressPackets(handle: Long): Long

        private external fun jniGetTelemetry(handle: Long): String?

        private external fun jniDestroy(handle: Long)

        private external fun jniRegisterFlowAttribution(bridge: Any): Long

        private external fun jniUnregisterFlowAttribution(token: Long)
    }

private object TunForwardingEvidenceNativeBindings {
    init {
        Tun2SocksNativeLoader.ensureLoaded()
    }

    fun getForwardingEvidence(handle: Long): String? = jniGetForwardingEvidence(handle)

    private external fun jniGetForwardingEvidence(handle: Long): String?
}

private val upstreamWireFields = setOf("socks5Address", "socks5Port", "socks5UnixPath")

internal fun encodeTunnelConfig(config: Tun2SocksConfig): String =
    insertWireFields(
        JsonObject(
            RipDpiEncodeDefaultsJson
                .encodeToJsonElement(config)
                .jsonObject
                .filterNot { (field, value) -> field in upstreamWireFields && value is JsonNull },
        ),
        PacketBackendWire.tunnelFields(config.packetBackendSocketPath),
    ) { it == "luaScriptBaseDir" }.toString()

class TunKernelIdentity(
    val interfaceName: String,
    val interfaceIndex: Int,
) {
    override fun toString(): String = "TunKernelIdentity(redacted)"
}

class TunKernelIdentityNativeBindings
    @Inject
    constructor() {
        fun readTunKernelIdentity(tunFd: Int): TunKernelIdentity? {
            Tun2SocksNativeLoader.ensureLoaded()
            return jniReadTunKernelIdentity(tunFd)
        }

        private external fun jniReadTunKernelIdentity(tunFd: Int): TunKernelIdentity?
    }
