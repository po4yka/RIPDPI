package com.poyka.ripdpi.core.xray

import com.poyka.ripdpi.core.XrayProtectController
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.profile.xray.VpnProviderState
import com.poyka.ripdpi.data.profile.xray.XrayProviderConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

class RipDpiXrayRuntime(
    private val owner: XrayRuntimeOwner,
    private val config: XrayProviderConfig = XrayProviderConfig(),
    private val readinessPollIntervalMs: Long = DefaultReadinessPollIntervalMs,
) {
    @Volatile
    private var lease: XrayRuntimeLease? = null

    val providerState: VpnProviderState
        get() = lease?.status?.state ?: VpnProviderState.Stopped

    val generation: Long?
        get() = lease?.generation

    fun observe(): XrayRuntimeStatus {
        val current = lease ?: return XrayRuntimeStatus()
        owner.observe(current)
        return current.status
    }

    suspend fun start(
        renderedConfig: String,
        protectController: XrayProtectController,
    ): Int {
        validateStart(renderedConfig)
        val acquired = owner.acquire(protectController).also { lease = it }
        try {
            val code = startNative(acquired, renderedConfig)
            return code
        } catch (cancelled: CancellationException) {
            owner.stop(acquired)
            throw cancelled
        } catch (failure: XrayRuntimeException) {
            stop()
            throw failure
        }
    }

    suspend fun awaitReady(timeoutMillis: Long = DefaultXrayReadyTimeoutMs) {
        val current = requireReadinessLease()
        try {
            awaitListener(current, timeoutMillis)
        } catch (cancelled: CancellationException) {
            owner.stop(current)
            throw cancelled
        } catch (failure: XrayRuntimeException) {
            stop()
            throw failure
        }
    }

    private fun validateStart(renderedConfig: String) {
        if (renderedConfig.isBlank()) throw XrayRuntimeException.InvalidConfig("rendered Xray config is blank")
        if (providerState != VpnProviderState.Stopped) {
            throw XrayRuntimeException.IllegalLifecycle("Xray session has not stopped")
        }
    }

    private suspend fun startNative(
        current: XrayRuntimeLease,
        renderedConfig: String,
    ): Int {
        val code =
            withTimeoutOrNull(DefaultXrayReadyTimeoutMs) {
                owner.start(current, renderedConfig).await()
            } ?: throw XrayRuntimeException.StartupFailed("Xray native start timed out", -1)
        if (code != 0) throw XrayRuntimeException.StartupFailed("Xray native start rejected config", code)
        return code
    }

    private fun requireReadinessLease(): XrayRuntimeLease {
        val current = lease
        if (current == null || providerState !in setOf(VpnProviderState.Starting, VpnProviderState.Running)) {
            throw XrayRuntimeException.IllegalLifecycle("Xray readiness requires an active start")
        }
        return current
    }

    private suspend fun awaitListener(
        current: XrayRuntimeLease,
        timeoutMillis: Long,
    ) {
        val ready =
            withTimeoutOrNull(timeoutMillis) {
                while (!isReady(owner.observe(current).await())) delay(readinessPollIntervalMs)
                true
            }
        if (ready != true) throw XrayRuntimeException.ReadinessTimeout("Xray listener readiness timed out")
    }

    private fun isReady(snapshot: XrayRuntimeStatus): Boolean {
        if (!snapshot.alive) throw XrayRuntimeException.Crashed("Xray exited during readiness")
        if (snapshot.state == VpnProviderState.Stopping) {
            throw XrayRuntimeException.IllegalLifecycle("Xray is stopping")
        }
        return snapshot.listenerReady
    }

    fun revokeProtection() {
        lease?.revokeProtection()
    }

    suspend fun stop(timeoutMillis: Long = DefaultXrayStopTimeoutMs): StopCause {
        val current = lease ?: return StopCause.AlreadyStopped
        val operation = owner.stop(current)
        return withTimeoutOrNull(timeoutMillis) { operation.await() } ?: StopCause.Pending
    }

    fun pollTelemetry(): NativeRuntimeSnapshot {
        val snapshot = observe()
        val state = snapshot.state
        return NativeRuntimeSnapshot.idle(source = "xray").copy(
            state = state.name.lowercase(),
            health =
                if (snapshot.failed) {
                    "failed"
                } else {
                    when (state) {
                        VpnProviderState.Running -> "healthy"
                        VpnProviderState.Stopped -> "idle"
                        else -> "transitioning"
                    }
                },
            ptRuntimeKind = "xray",
            ptRuntimeState = state.name.lowercase(),
            ptRuntimeVersion = snapshot.version,
            listenerAddress = if (snapshot.listenerReady) "127.0.0.1:${config.localInboundPort}" else null,
        )
    }
}

sealed interface StopCause {
    data object Clean : StopCause

    data object AlreadyStopped : StopCause

    data object Pending : StopCause

    data class Failed(
        val detail: String,
    ) : StopCause
}

sealed class XrayRuntimeException(
    message: String,
) : Exception(message) {
    class InvalidConfig(
        message: String,
    ) : XrayRuntimeException(message)

    class IllegalLifecycle(
        message: String,
    ) : XrayRuntimeException(message)

    class StartupFailed(
        message: String,
        val code: Int,
    ) : XrayRuntimeException(message)

    class ReadinessTimeout(
        message: String,
    ) : XrayRuntimeException(message)

    class Crashed(
        message: String,
    ) : XrayRuntimeException(message)
}

internal const val DefaultXrayReadyTimeoutMs = 5_000L
internal const val DefaultXrayStopTimeoutMs = 3_000L
internal const val DefaultReadinessPollIntervalMs = 50L
