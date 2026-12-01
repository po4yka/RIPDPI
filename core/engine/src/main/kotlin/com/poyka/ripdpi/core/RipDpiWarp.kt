package com.poyka.ripdpi.core

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Thin JNI binding surface over the WARP (WireGuard) native session in
 * `libripdpi-warp.so` (Rust crate `ripdpi-warp-android`). Each method maps 1:1
 * onto an `external` JNI function; the interface exists so the lifecycle can
 * be faked in unit tests.
 *
 * ## Handle lifecycle and ordering
 * One session runs through [create] -> [start] -> [stop] -> [destroy], in that
 * order. [create] returns an opaque non-zero `Long` handle (a native registry
 * key, not a pointer), or `0` on failure. [start] runs the tunnel; [stop]
 * signals it to unwind; [destroy] removes the session from the registry. After
 * [destroy] returns the handle is dead and must never be reused.
 *
 * ## Idempotency
 * [stop] and [destroy] are both idempotent: each is a silent no-op when the
 * handle is unknown or already retired. [start] on an unknown handle returns
 * the error code `1` rather than blocking.
 *
 * ## fd ownership
 * The WARP runtime adopts no externally supplied file descriptors — it opens
 * and closes its own WireGuard UDP socket and loopback SOCKS listener. That
 * outbound UDP socket is kept off the VPN tunnel via the
 * [RipDpiWarpNativeBindings.jniRegisterVpnProtect] callback — see the
 * `vpnservice-protect-invariant` rule.
 *
 * ## Error mapping
 * The lifecycle bindings report failure purely through return values, **not**
 * Java exceptions: [create] returns `0`, and [start] returns `0` (clean exit),
 * `1` (unknown handle) or `2` (runtime error). A contained Rust panic is
 * absorbed by the FFI boundary and surfaces as the same sentinel.
 *
 * ## Blocking
 * [start] **blocks for the whole tunnel lifetime** — it builds a Tokio runtime
 * and runs the session to completion — so always invoke it on a background
 * dispatcher. [create], [stop], [destroy] and [pollTelemetry] are non-blocking.
 *
 * See `docs/architecture/JNI_CONTRACT.md` §4 (handle lifecycle), §6 (panic
 * containment), §7 (error mapping) and §10 (VpnService.protect callback).
 */
interface RipDpiWarpBindings {
    /** Creates a WARP session from [configJson]; returns its handle, or `0` on failure. */
    fun create(configJson: String): Long

    /**
     * Runs the WARP tunnel for [handle] and **blocks** until it stops. Returns
     * `0` on a clean exit, `1` for an unknown handle, or `2` on a runtime error.
     */
    fun start(handle: Long): Int

    /** Signals the tunnel to shut down; an idempotent no-op when [handle] is unknown. */
    fun stop(handle: Long)

    fun pollTelemetry(handle: Long): String?

    /** Retires the session for [handle]; an idempotent no-op when already removed. */
    fun destroy(handle: Long)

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

/**
 * Stateless JNI binding for WARP account provisioning. [executeProvisioning]
 * takes no handle: it runs a one-shot request and returns a JSON result, or
 * `null` on failure / a contained panic. It does not touch the runtime session
 * registry, so it has no lifecycle ordering constraints.
 */
interface RipDpiWarpProvisioningBindings {
    fun executeProvisioning(requestJson: String): String?
}

/**
 * Stateless JNI binding for WARP endpoint probing. [probeEndpoint] takes no
 * handle: it runs a one-shot reachability/RTT probe and returns a JSON result,
 * or `null` on failure / a contained panic. Like [RipDpiWarpProvisioningBindings]
 * it is independent of the runtime session lifecycle. The service must hold
 * [controller][WarpProbeSocketController] until the blocking call returns.
 */
interface RipDpiWarpEndpointProbeBindings {
    fun probeEndpoint(
        requestJson: String,
        controller: WarpProbeSocketController,
    ): String?
}

object RipDpiWarpNativeLoader {
    init {
        System.loadLibrary("ripdpi-warp")
    }

    fun ensureLoaded() = Unit
}

class RipDpiWarpNativeBindings
    @Inject
    constructor() :
    RipDpiWarpBindings,
        RipDpiWarpProvisioningBindings,
        RipDpiWarpEndpointProbeBindings {
        companion object {
            init {
                RipDpiWarpNativeLoader.ensureLoaded()
            }

            /**
             * Register a VPN socket protection callback for the WARP library.
             *
             * Stores a JNI `GlobalRef` to the [vpnService] so the native WARP
             * runtime can call `VpnService.protect(fd)` directly on its WireGuard
             * UDP socket. Must be called **before** [RipDpiWarpBindings.create]/
             * [RipDpiWarpBindings.start] so the socket is protected the moment it
             * is opened; registering later risks a routing loop into the TUN (see
             * the `vpnservice-protect-invariant` rule). The `GlobalRef` is
             * process-global and is released only by [jniUnregisterVpnProtect].
             *
             * Returns a generation token identifying this registration. Keep it
             * and pass it to [jniUnregisterVpnProtect] so a stale unregister from
             * a superseded VPN session cannot clear a newer session's callback.
             * A `0` return means registration failed.
             */
            @JvmStatic
            external fun jniRegisterVpnProtect(vpnService: Any): Long

            /**
             * Unregister the WARP VPN socket protection callback and release the
             * `GlobalRef` held since [jniRegisterVpnProtect], passing back the
             * [token] that call returned. The callback is cleared only if the
             * registry slot still carries that generation; a stale token (a
             * superseded session) or a `0` token is a safe no-op. Call when the
             * VPN service stops, after the WARP session has been stopped/destroyed.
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

        override fun registerReadinessListener(
            handle: Long,
            listener: RuntimeReadinessListener,
        ): Long = jniRegisterReadinessListener(handle, listener)

        override fun unregisterReadinessListener(handle: Long) {
            jniUnregisterReadinessListener(handle)
        }

        override fun executeProvisioning(requestJson: String): String? = jniExecuteProvisioning(requestJson)

        override fun probeEndpoint(
            requestJson: String,
            controller: WarpProbeSocketController,
        ): String? = jniProbeEndpointWithController(requestJson, controller)

        private external fun jniCreate(configJson: String): Long

        private external fun jniStart(handle: Long): Int

        private external fun jniStop(handle: Long)

        private external fun jniPollTelemetry(handle: Long): String?

        private external fun jniDestroy(handle: Long)

        private external fun jniRegisterReadinessListener(
            handle: Long,
            listener: Any,
        ): Long

        private external fun jniUnregisterReadinessListener(handle: Long)

        private external fun jniExecuteProvisioning(requestJson: String): String?

        // Keep the original JNI ABI; the minified JNI test calls it by reflection.
        @Suppress("UnusedPrivateMember")
        private external fun jniProbeEndpoint(requestJson: String): String?

        private external fun jniProbeEndpointWithController(
            requestJson: String,
            controller: WarpProbeSocketController,
        ): String?
    }

@Singleton
class NativeWarpKeyPairGenerator
    @Inject
    constructor() : WarpKeyPairGenerator {
        override suspend fun generate(): WarpKeyPair =
            withContext(Dispatchers.IO) {
                val payload =
                    RipDpiWarpKeyPairNativeBindings.generate()
                        ?: throw IOException("Could not generate WARP keys")
                Json.decodeFromString(WarpKeyPair.serializer(), payload)
            }
    }

internal object RipDpiWarpKeyPairNativeBindings {
    fun generate(): String? {
        RipDpiWarpNativeLoader.ensureLoaded()
        return jniGenerateKeyPair()
    }

    private external fun jniGenerateKeyPair(): String?
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class WarpKeyPairModule {
    @Binds
    abstract fun bindGenerator(generator: NativeWarpKeyPairGenerator): WarpKeyPairGenerator
}
