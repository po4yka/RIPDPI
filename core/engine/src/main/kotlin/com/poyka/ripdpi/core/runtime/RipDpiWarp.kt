package com.poyka.ripdpi.core.runtime

import com.poyka.ripdpi.core.RelaySocketProtection
import com.poyka.ripdpi.core.ResolvedRipDpiWarpConfig
import com.poyka.ripdpi.core.ResolvedRipDpiWarpEndpoint
import com.poyka.ripdpi.core.RipDpiWarpAmneziaConfig
import com.poyka.ripdpi.core.RipDpiWarpBindings
import com.poyka.ripdpi.core.RipDpiWarpManualEndpointConfig
import com.poyka.ripdpi.core.RipDpiWarpRuntime
import com.poyka.ripdpi.core.decodeNativeRuntimeSnapshot
import com.poyka.ripdpi.core.runtime.lifetime.HandleReservation
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.status.NativeError
import com.poyka.ripdpi.serialization.RipDpiContractJson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

private val warpJson = RipDpiContractJson

@Serializable
private data class WarpRuntimeNativeConfig(
    val enabled: Boolean,
    val profileId: String,
    val accountKind: String,
    val deviceId: String,
    val accessToken: String,
    val clientId: String? = null,
    val privateKey: String,
    val publicKey: String,
    val peerPublicKey: String,
    val interfaceAddressV4: String? = null,
    val interfaceAddressV6: String? = null,
    val endpoint: ResolvedRipDpiWarpEndpoint,
    val routeMode: String,
    val routeHosts: String,
    val builtInRulesEnabled: Boolean,
    val endpointSelectionMode: String,
    val manualEndpoint: RipDpiWarpManualEndpointConfig,
    val scannerEnabled: Boolean,
    val scannerParallelism: Int,
    val scannerMaxRttMs: Int,
    val amnezia: RipDpiWarpAmneziaConfig,
    val localSocksHost: String,
    val localSocksPort: Int,
    val mtu: Int,
    val socketProtection: RelaySocketProtection,
)

class RipDpiWarp(
    private val nativeBindings: RipDpiWarpBindings,
) : RipDpiWarpRuntime {
    private companion object {
        private const val ReadyPollIntervalMs = 50L
    }

    private val reservations = HandleReservation()

    @Volatile private var readinessSignal: CompletableDeferred<Unit>? = null

    @Volatile private var handle = 0L

    @Suppress("TooGenericExceptionCaught", "LongMethod")
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override suspend fun start(config: ResolvedRipDpiWarpConfig): Int {
        val startupSignal = CompletableDeferred<Unit>()
        val nativeConfig =
            WarpRuntimeNativeConfig(
                enabled = config.enabled,
                profileId = config.profileId,
                accountKind = config.accountKind,
                deviceId = config.deviceId,
                accessToken = config.accessToken,
                clientId = config.clientId,
                privateKey = config.privateKey,
                publicKey = config.publicKey,
                peerPublicKey = config.peerPublicKey,
                interfaceAddressV4 = config.interfaceAddressV4,
                interfaceAddressV6 = config.interfaceAddressV6,
                endpoint = config.endpoint,
                routeMode = config.routeMode,
                routeHosts = config.routeHosts,
                builtInRulesEnabled = config.builtInRulesEnabled,
                endpointSelectionMode = config.endpointSelectionMode,
                manualEndpoint = config.manualEndpoint,
                scannerEnabled = config.scannerEnabled,
                scannerParallelism = config.scannerParallelism,
                scannerMaxRttMs = config.scannerMaxRttMs,
                amnezia = config.amnezia,
                localSocksHost = config.localSocksHost,
                localSocksPort = config.localSocksPort,
                mtu = config.mtu,
                socketProtection = config.socketProtection,
            )
        val createdHandle =
            reservations.withExclusive {
                if (handle != 0L) {
                    throw NativeError.AlreadyRunning("WARP")
                }
                readinessSignal = startupSignal
                try {
                    val newHandle =
                        withContext(NonCancellable) {
                            withContext(Dispatchers.IO) {
                                nativeBindings.create(warpJson.encodeToString(nativeConfig))
                            }.also { if (it != 0L) handle = it }
                        }
                    if (newHandle == 0L) {
                        throw NativeError.SessionCreationFailed("warp")
                    }
                    newHandle
                } catch (error: Exception) {
                    readinessSignal = null
                    startupSignal.completeExceptionally(error)
                    throw error
                }
            }

        try {
            withContext(Dispatchers.IO) {
                nativeBindings.registerReadinessListener(createdHandle) { startupSignal.complete(Unit) }
            }

            yield()

            val completionHandle =
                currentCoroutineContext().job.invokeOnCompletion {
                    try {
                        if (handle == createdHandle && createdHandle != 0L) {
                            nativeBindings.stop(createdHandle)
                        }
                    } catch (_: IllegalStateException) {
                    }
                }
            return try {
                withContext(Dispatchers.IO) { nativeBindings.start(createdHandle) }
            } finally {
                completionHandle.dispose()
            }
        } catch (error: Exception) {
            startupSignal.completeExceptionally(error)
            throw error
        } finally {
            reservations.withExclusiveNonCancellable {
                runCatching { nativeBindings.unregisterReadinessListener(createdHandle) }
                if (handle == createdHandle) {
                    try {
                        nativeBindings.destroy(createdHandle)
                    } finally {
                        handle = 0L
                    }
                }
                if (!startupSignal.isCompleted) {
                    startupSignal.completeExceptionally(IllegalStateException("WARP exited before becoming ready"))
                }
                if (readinessSignal === startupSignal) {
                    readinessSignal = null
                }
            }
        }
    }

    override suspend fun awaitReady(timeoutMillis: Long) {
        val startupSignal = readinessSignal ?: throw NativeError.NotRunning("WARP")
        awaitRuntimeReady(
            startupSignal = startupSignal,
            timeoutMillis = timeoutMillis,
            pollIntervalMillis = ReadyPollIntervalMs,
            timeoutMessagePrefix = "WARP readiness timed out",
            pollTelemetry = ::pollTelemetry,
        )
    }

    override suspend fun stop() {
        reservations.withExclusiveNonCancellable {
            val activeHandle = handle
            if (activeHandle != 0L) {
                withContext(Dispatchers.IO) { nativeBindings.stop(activeHandle) }
            }
        }
    }

    override suspend fun pollTelemetry(): NativeRuntimeSnapshot {
        val telemetryJson =
            reservations.withReservationOrNull({ handle }) { currentHandle ->
                withContext(Dispatchers.IO) { nativeBindings.pollTelemetry(currentHandle) }
            }
        return telemetryJson
            ?.takeIf { it.isNotBlank() }
            ?.let(warpJson::decodeNativeRuntimeSnapshot)
            ?: NativeRuntimeSnapshot.idle(source = "warp")
    }
}
