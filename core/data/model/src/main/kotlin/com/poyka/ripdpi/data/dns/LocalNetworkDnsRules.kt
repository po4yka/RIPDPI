package com.poyka.ripdpi.data.dns

import kotlinx.coroutines.flow.Flow

data class LocalNetworkDnsState(
    val scopeKey: String? = null,
    val enabled: Boolean = false,
    val resolver: String? = null,
    val wifiAvailable: Boolean = false,
) {
    override fun toString(): String = "LocalNetworkDnsState(enabled=$enabled, wifiAvailable=$wifiAvailable)"
}

interface LocalNetworkDnsRules {
    val state: Flow<LocalNetworkDnsState>

    fun refresh()

    suspend fun setEnabled(
        scopeKey: String,
        enabled: Boolean,
    )
}

fun interface LocalNetworkHostResolver {
    fun resolveLocalNetworkHost(host: String): Array<String>
}
