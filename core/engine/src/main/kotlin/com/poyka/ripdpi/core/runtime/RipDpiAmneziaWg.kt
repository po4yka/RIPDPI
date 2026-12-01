package com.poyka.ripdpi.core.runtime

import com.poyka.ripdpi.core.ResolvedRipDpiAmneziaWgConfig
import com.poyka.ripdpi.core.RipDpiAmneziaWgBindings
import com.poyka.ripdpi.core.RipDpiAmneziaWgRuntime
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
import kotlinx.serialization.encodeToString

private val amneziaWgJson = RipDpiContractJson

class RipDpiAmneziaWg(
    private val nativeBindings: RipDpiAmneziaWgBindings,
) : RipDpiAmneziaWgRuntime {
    private companion object {
        private const val ReadyPollIntervalMs = 50L
        private const val TimeoutMessagePrefix = "AmneziaWG readiness timed out"
        private const val Source = "amneziawg"
    }

    private val reservations = HandleReservation()

    @Volatile private var readinessSignal: CompletableDeferred<Unit>? = null

    @Volatile private var handle = 0L

    @Suppress("TooGenericExceptionCaught")
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override suspend fun start(config: ResolvedRipDpiAmneziaWgConfig): Int {
        val startupSignal = CompletableDeferred<Unit>()
        val createdHandle =
            reservations.withExclusive {
                if (handle != 0L) {
                    throw NativeError.AlreadyRunning("AmneziaWG")
                }
                readinessSignal = startupSignal
                try {
                    val newHandle =
                        withContext(NonCancellable) {
                            withContext(Dispatchers.IO) {
                                nativeBindings.create(amneziaWgJson.encodeToString(config))
                            }.also { if (it != 0L) handle = it }
                        }
                    if (newHandle == 0L) {
                        throw NativeError.SessionCreationFailed(Source)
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
                    startupSignal.completeExceptionally(
                        IllegalStateException("AmneziaWG exited before becoming ready"),
                    )
                }
                if (readinessSignal === startupSignal) {
                    readinessSignal = null
                }
            }
        }
    }

    override suspend fun awaitReady(timeoutMillis: Long) {
        val startupSignal = readinessSignal ?: throw NativeError.NotRunning("AmneziaWG")
        awaitRuntimeReady(
            startupSignal = startupSignal,
            timeoutMillis = timeoutMillis,
            pollIntervalMillis = ReadyPollIntervalMs,
            timeoutMessagePrefix = TimeoutMessagePrefix,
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
            ?.let(amneziaWgJson::decodeNativeRuntimeSnapshot)
            ?: NativeRuntimeSnapshot.idle(source = Source)
    }
}
