package com.poyka.ripdpi.core.runtime

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.core.ProxyForwardingEvidence
import com.poyka.ripdpi.core.RipDpiProxyBindings
import com.poyka.ripdpi.core.RipDpiProxyForwardingEvidenceBindings
import com.poyka.ripdpi.core.RipDpiProxyJsonCodec
import com.poyka.ripdpi.core.RipDpiProxyNativeForwardingEvidenceBindings
import com.poyka.ripdpi.core.RipDpiProxyPreferences
import com.poyka.ripdpi.core.RipDpiProxyRuntime
import com.poyka.ripdpi.core.decodeNativeRuntimeSnapshot
import com.poyka.ripdpi.core.decodeProxyForwardingEvidence
import com.poyka.ripdpi.core.engine.BuildConfig
import com.poyka.ripdpi.core.runtime.lifetime.HandleReservation
import com.poyka.ripdpi.core.withDebugProxyLogDefault
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.network.NativeNetworkSnapshot
import com.poyka.ripdpi.data.status.NativeError
import com.poyka.ripdpi.serialization.RipDpiJson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

private const val readyLogPollInterval = 20L

class RipDpiProxy : RipDpiProxyRuntime {
    private val nativeBindings: RipDpiProxyBindings
    private val forwardingEvidenceBindings: RipDpiProxyForwardingEvidenceBindings

    constructor(nativeBindings: RipDpiProxyBindings) {
        this.nativeBindings = nativeBindings
        this.forwardingEvidenceBindings =
            nativeBindings as? RipDpiProxyForwardingEvidenceBindings
                ?: RipDpiProxyNativeForwardingEvidenceBindings
    }

    internal constructor(
        nativeBindings: RipDpiProxyBindings,
        forwardingEvidenceBindings: RipDpiProxyForwardingEvidenceBindings,
    ) {
        this.nativeBindings = nativeBindings
        this.forwardingEvidenceBindings = forwardingEvidenceBindings
    }

    private companion object {
        private const val READY_POLL_INTERVAL_MS = 50L
    }

    private val json = RipDpiJson
    private val reservations = HandleReservation()

    @Volatile private var handle = 0L

    @Volatile private var readinessSignal: CompletableDeferred<Unit>? = null

    @Suppress("TooGenericExceptionCaught")
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override suspend fun startProxy(preferences: RipDpiProxyPreferences): Int {
        val startupSignal = CompletableDeferred<Unit>()
        val handle =
            reservations.withExclusive {
                if (this.handle != 0L) {
                    throw NativeError.AlreadyRunning("Proxy")
                }

                readinessSignal = startupSignal
                try {
                    val createdHandle =
                        withContext(NonCancellable) {
                            withContext(Dispatchers.IO) {
                                val config =
                                    RipDpiProxyJsonCodec.prepareNativeCreateJson(
                                        preferences.toNativeConfigJson(),
                                    )
                                val runtimeConfig = if (BuildConfig.DEBUG) withDebugProxyLogDefault(config) else config
                                nativeBindings.create(runtimeConfig)
                            }.also { if (it != 0L) this@RipDpiProxy.handle = it }
                        }
                    if (createdHandle == 0L) {
                        Logger.e(tag = LogTags.ENGINE) { "Proxy native session creation returned null handle" }
                        throw NativeError.SessionCreationFailed("proxy")
                    }
                    Logger.d(tag = LogTags.ENGINE) { "Proxy native session created: handle=$createdHandle" }
                    createdHandle
                } catch (error: Exception) {
                    readinessSignal = null
                    startupSignal.completeExceptionally(error)
                    throw error
                }
            }

        try {
            withContext(Dispatchers.IO) {
                nativeBindings.registerReadinessListener(handle) { startupSignal.complete(Unit) }
            }

            yield()

            val capturedHandle = handle
            val completionHandle =
                currentCoroutineContext().job.invokeOnCompletion {
                    try {
                        if (this@RipDpiProxy.handle == capturedHandle && capturedHandle != 0L) {
                            nativeBindings.stop(capturedHandle)
                        }
                    } catch (_: IllegalStateException) {
                    }
                }
            return try {
                withContext(Dispatchers.IO) { nativeBindings.start(handle) }
            } finally {
                completionHandle.dispose()
            }
        } catch (error: Exception) {
            startupSignal.completeExceptionally(error)
            throw error
        } finally {
            reservations.withExclusiveNonCancellable {
                runCatching { nativeBindings.unregisterReadinessListener(handle) }
                if (this.handle == handle) {
                    try {
                        nativeBindings.destroy(handle)
                    } finally {
                        this.handle = 0L
                    }
                }
                if (!startupSignal.isCompleted) {
                    startupSignal.completeExceptionally(IllegalStateException("Proxy exited before becoming ready"))
                }
                if (readinessSignal === startupSignal) {
                    readinessSignal = null
                }
            }
        }
    }

    override suspend fun awaitReady(timeoutMillis: Long) {
        val startupSignal = readinessSignal ?: throw NativeError.NotRunning("Proxy")

        Logger.d(tag = LogTags.ENGINE) { "Awaiting proxy readiness (timeout=${timeoutMillis}ms)" }
        awaitRuntimeReady(
            startupSignal = startupSignal,
            timeoutMillis = timeoutMillis,
            pollIntervalMillis = READY_POLL_INTERVAL_MS,
            timeoutMessagePrefix = "Timed out waiting for proxy readiness",
            pollTelemetry = { pollTelemetry() },
            onPoll = { telemetry, pollCount ->
                if (pollCount % readyLogPollInterval == 0L) {
                    Logger.d(tag = LogTags.ENGINE) { "Proxy readiness: state=${telemetry.state} polls=$pollCount" }
                }
            },
            onTimeout = { details -> Logger.w(tag = LogTags.ENGINE) { "$details after ${timeoutMillis}ms" } },
        )
    }

    override suspend fun stopProxy() {
        reservations.withExclusiveNonCancellable {
            if (handle == 0L) {
                throw NativeError.NotRunning("Proxy")
            }

            nativeBindings.stop(handle)
        }
    }

    override suspend fun updateNetworkSnapshot(snapshot: NativeNetworkSnapshot) {
        val snapshotJson = json.encodeToString(NativeNetworkSnapshot.serializer(), snapshot)
        reservations.withReservationOrNull({ handle }) { currentHandle ->
            withContext(Dispatchers.IO) { nativeBindings.updateNetworkSnapshot(currentHandle, snapshotJson) }
        }
    }

    override suspend fun pollTelemetry(): NativeRuntimeSnapshot {
        val payload =
            reservations.withReservationOrNull({ handle }) { currentHandle ->
                withContext(Dispatchers.IO) { nativeBindings.pollTelemetry(currentHandle) }
            }
        return payload
            ?.takeIf { it.isNotBlank() }
            ?.let(json::decodeNativeRuntimeSnapshot)
            ?: NativeRuntimeSnapshot.idle(source = "proxy")
    }

    override suspend fun pollForwardingEvidence(): ProxyForwardingEvidence {
        val payload =
            reservations.withReservationOrNull({ handle }) { currentHandle ->
                withContext(Dispatchers.IO) { forwardingEvidenceBindings.pollForwardingEvidence(currentHandle) }
            }
        return payload
            ?.takeIf { it.isNotBlank() }
            ?.let(json::decodeProxyForwardingEvidence)
            ?: ProxyForwardingEvidence.Empty
    }
}
