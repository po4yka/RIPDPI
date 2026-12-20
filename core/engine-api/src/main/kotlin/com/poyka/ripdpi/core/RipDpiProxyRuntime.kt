package com.poyka.ripdpi.core

import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.network.NativeNetworkSnapshot
import kotlinx.serialization.Serializable

fun interface ProxyRuntimeConfig {
    fun toNativeConfigJson(): String
}

interface RipDpiProxyRuntime {
    suspend fun startProxy(preferences: ProxyRuntimeConfig): Int

    suspend fun awaitReady(timeoutMillis: Long = defaultProxyReadyTimeoutMs)

    suspend fun stopProxy()

    suspend fun pollTelemetry(): NativeRuntimeSnapshot

    suspend fun pollForwardingEvidence(): ProxyForwardingEvidence = ProxyForwardingEvidence.Empty

    suspend fun updateNetworkSnapshot(snapshot: NativeNetworkSnapshot)
}

internal const val defaultProxyReadyTimeoutMs = 5_000L

@Serializable
data class ProxyForwardingEvidence(
    val proxyClientSocketsAccepted: Long = 0,
    val upstreamSocketCreated: Long = 0,
    val upstreamOpened: Long = 0,
    val upstreamOpenFailures: Long = 0,
    val protectAttempted: Long = 0,
    val protectSucceeded: Long = 0,
    val protectRejected: Long = 0,
    val protectErrors: Long = 0,
    val upstreamApplicationBytes: Long = 0,
    val firstUpstreamApplicationForwardedAt: Long? = null,
    val lastUpstreamApplicationForwardedAt: Long? = null,
) {
    companion object {
        val Empty = ProxyForwardingEvidence()
    }
}

interface RipDpiProxyFactory {
    fun create(): RipDpiProxyRuntime
}
