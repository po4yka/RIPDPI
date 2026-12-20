package com.poyka.ripdpi.core.runtime

import com.poyka.ripdpi.core.RelayNativeConfigSchemaVersion
import com.poyka.ripdpi.core.ResolvedRipDpiRelayConfig
import com.poyka.ripdpi.core.RipDpiRelayBindings
import com.poyka.ripdpi.core.RipDpiRelayRuntime
import com.poyka.ripdpi.core.decodeNativeRuntimeSnapshot
import com.poyka.ripdpi.core.runtime.lifetime.HandleReservation
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.status.NativeError
import com.poyka.ripdpi.serialization.RipDpiJson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.serialization.encodeToString

private val relayJson = RipDpiJson

class RipDpiRelay(
    private val nativeBindings: RipDpiRelayBindings,
) : RipDpiRelayRuntime {
    private companion object {
        private const val InvalidConfiguration = -1L
        private const val UnsupportedSchema = -2L
        private const val ReadyPollIntervalMs = 50L
    }

    private val reservations = HandleReservation()

    @Volatile private var readinessSignal: CompletableDeferred<Unit>? = null

    @Volatile private var handle = 0L

    @Suppress("TooGenericExceptionCaught")
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override suspend fun start(config: ResolvedRipDpiRelayConfig): Int {
        if (config.schemaVersion != RelayNativeConfigSchemaVersion) throw NativeError.UnsupportedSchema("relay")
        val startupSignal = CompletableDeferred<Unit>()
        val createdHandle =
            reservations.withExclusive {
                if (handle != 0L) {
                    throw NativeError.AlreadyRunning("relay")
                }
                readinessSignal = startupSignal
                try {
                    withContext(NonCancellable) {
                        val result =
                            withContext(Dispatchers.IO) {
                                nativeBindings.create(relayJson.encodeToString(config))
                            }
                        when {
                            result > 0L -> result.also { handle = it }
                            result == InvalidConfiguration -> throw NativeError.InvalidConfiguration("relay")
                            result == UnsupportedSchema -> throw NativeError.UnsupportedSchema("relay")
                            else -> throw NativeError.SessionCreationFailed("relay")
                        }
                    }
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
            return runNativeSession({ nativeBindings.start(createdHandle) }, ::stop)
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
                    startupSignal.completeExceptionally(IllegalStateException("Relay exited before becoming ready"))
                }
                if (readinessSignal === startupSignal) {
                    readinessSignal = null
                }
            }
        }
    }

    override suspend fun awaitReady(timeoutMillis: Long) {
        val startupSignal = readinessSignal ?: throw NativeError.NotRunning("relay")
        awaitRuntimeReady(
            startupSignal = startupSignal,
            timeoutMillis = timeoutMillis,
            pollIntervalMillis = ReadyPollIntervalMs,
            timeoutMessagePrefix = "Relay readiness timed out",
            pollTelemetry = { pollTelemetry() },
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
            ?.let(relayJson::decodeNativeRuntimeSnapshot)
            ?: NativeRuntimeSnapshot.idle(source = "relay")
    }
}
