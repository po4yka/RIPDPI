package com.poyka.ripdpi.core.runtime

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.core.Tun2SocksBindings
import com.poyka.ripdpi.core.Tun2SocksConfig
import com.poyka.ripdpi.core.Tun2SocksConfigSchemaVersion
import com.poyka.ripdpi.core.TunForwardingEvidence
import com.poyka.ripdpi.core.decodeNativeRuntimeSnapshot
import com.poyka.ripdpi.core.encodeTunnelConfig
import com.poyka.ripdpi.core.runtime.lifetime.HandleReservation
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.TunnelStats
import com.poyka.ripdpi.data.status.NativeError
import com.poyka.ripdpi.serialization.RipDpiJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class Tun2SocksTunnel(
    private val nativeBindings: Tun2SocksBindings,
) {
    private val telemetryJson = RipDpiJson
    private val reservations = HandleReservation()
    private var handle = 0L

    private var flowAttributionToken = 0L

    @Suppress("ThrowsCount", "TooGenericExceptionCaught")
    suspend fun start(
        config: Tun2SocksConfig,
        tunFd: Int,
        flowAttributionBridge: Any? = null,
    ) {
        reservations.withExclusive {
            if (handle != 0L) {
                throw NativeError.AlreadyRunning("Tunnel")
            }
            require(config.schemaVersion == Tun2SocksConfigSchemaVersion) {
                "Unsupported tunnel native config schema version: ${config.schemaVersion}; " +
                    "expected $Tun2SocksConfigSchemaVersion"
            }

            val createdHandle =
                withContext(NonCancellable) {
                    withContext(Dispatchers.IO) {
                        nativeBindings.create(encodeTunnelConfig(config))
                    }.also { handle = it }
                }
            if (createdHandle == 0L) {
                Logger.e(tag = LogTags.ENGINE) { "Tunnel native session creation returned null handle" }
                throw NativeError.SessionCreationFailed("tunnel")
            }
            Logger.d(tag = LogTags.ENGINE) { "Tunnel native session created: handle=$createdHandle" }

            var startAttempted = false
            try {
                if (config.uidPolicyMode != "disarmed" && flowAttributionBridge == null) {
                    throw NativeError.SessionCreationFailed("tunnel flow attribution")
                }
                if (flowAttributionBridge != null) {
                    val registrationToken =
                        withContext(NonCancellable) {
                            withContext(Dispatchers.IO) {
                                nativeBindings.registerFlowAttribution(flowAttributionBridge)
                            }.also { flowAttributionToken = it }
                        }
                    if (registrationToken == 0L && config.uidPolicyMode != "disarmed") {
                        throw NativeError.SessionCreationFailed("tunnel flow attribution")
                    }
                }
                currentCoroutineContext().ensureActive()
                startAttempted = true
                withContext(Dispatchers.IO) {
                    nativeBindings.start(createdHandle, tunFd)
                }
                Logger.d(tag = LogTags.ENGINE) { "Tunnel native start completed: tunFd=$tunFd" }
                currentCoroutineContext().ensureActive()
            } catch (error: Exception) {
                withContext(NonCancellable) {
                    runCatching { releaseSession(createdHandle, stopWorker = startAttempted) }
                        .onFailure(error::addSuppressed)
                }
                throw error
            }
        }
    }

    suspend fun stop() {
        reservations.withExclusiveNonCancellable {
            if (handle == 0L) {
                throw NativeError.NotRunning("Tunnel")
            }
            releaseSession(handle, stopWorker = true)
        }
    }

    private suspend fun releaseSession(
        currentHandle: Long,
        stopWorker: Boolean,
    ) {
        val attributionToken = flowAttributionToken
        flowAttributionToken = 0L
        withContext(Dispatchers.IO) {
            val attributionFailure =
                runCatching {
                    if (attributionToken != 0L) nativeBindings.unregisterFlowAttribution(attributionToken)
                }.exceptionOrNull()
            runCatching {
                if (stopWorker) nativeBindings.stop(currentHandle)
                nativeBindings.destroy(currentHandle)
                handle = 0L
            }.onFailure { cleanupFailure ->
                attributionFailure?.let(cleanupFailure::addSuppressed)
            }.getOrThrow()
            attributionFailure?.let { throw it }
        }
    }

    suspend fun stats(): TunnelStats =
        reservations.withReservationOrNull({ handle }) { currentHandle ->
            val nativeStats =
                withContext(Dispatchers.IO) {
                    nativeBindings.getStats(currentHandle)
                }
            TunnelStats.fromNative(nativeStats)
        } ?: TunnelStats()

    suspend fun <T> withSessionHandle(block: suspend (Long) -> T): T? =
        reservations.withReservationOrNull({ handle }, block)

    suspend fun telemetry(): NativeRuntimeSnapshot =
        reservations
            .withReservationOrNull({ handle }) { currentHandle ->
                withContext(Dispatchers.IO) {
                    nativeBindings.getTelemetry(currentHandle) to nativeBindings.getIcmpIngressPackets(currentHandle)
                }
            }?.let { (json, icmpIngressPackets) ->
                json
                    ?.takeIf { it.isNotBlank() }
                    ?.let(telemetryJson::decodeNativeRuntimeSnapshot)
                    ?.let { snapshot ->
                        snapshot.copy(
                            tunnelStats = snapshot.tunnelStats.copy(icmpIngressPackets = icmpIngressPackets),
                        )
                    }
            }
            ?: NativeRuntimeSnapshot.idle(source = "tunnel")

    suspend fun forwardingEvidence(): TunForwardingEvidence =
        reservations
            .withReservationOrNull({ handle }) { currentHandle ->
                withContext(Dispatchers.IO) {
                    nativeBindings.getForwardingEvidence(currentHandle)
                }
            }?.takeIf { it.isNotBlank() }
            ?.let { telemetryJson.decodeFromString(TunForwardingEvidence.serializer(), it) }
            ?: TunForwardingEvidence()
}
