package com.poyka.ripdpi.service.dns

import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import com.poyka.ripdpi.data.network.AndroidLocalNetworkAccess
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.network.WifiNetworkIdentityTuple
import com.poyka.ripdpi.service.platform.network.PhysicalNetworkObserver
import com.poyka.ripdpi.service.platform.network.PhysicalNetworkSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject

internal data class LocalDnsNetwork(
    val network: Network,
    val scopeKey: String,
    val resolver: String?,
    val domains: String?,
    val physicalRevision: Long,
    val identityRevision: Long,
) {
    override fun toString(): String = "LocalDnsNetwork([REDACTED])"
}

internal interface LocalDnsSelection {
    val changes: Flow<Unit>

    fun wifiAvailable(): Boolean

    fun current(waitForIdentity: Boolean = false): LocalDnsNetwork?

    fun refresh()
}

internal class AndroidLocalDnsNetwork
    @Inject
    constructor(
        private val physical: PhysicalNetworkObserver,
        private val identity: LocalDnsWifiIdentity,
        private val access: AndroidLocalNetworkAccess,
    ) : LocalDnsSelection {
        override val changes: Flow<Unit> = combine(physical.changes, identity.changes) { _, _ -> }

        override fun wifiAvailable(): Boolean =
            physical.selectedPhysicalSnapshot()?.capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true

        override fun refresh() = identity.refresh()

        override fun current(waitForIdentity: Boolean): LocalDnsNetwork? {
            val revision = physical.changes.value
            val selected =
                physical.selectedPhysicalSnapshot()?.takeIf {
                    it.capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && access.hasAccess()
                } ?: return null
            if (waitForIdentity) identity.awaitFirstReport(selected.network)
            val identityRevision = identity.changes.value
            return identity
                .get(selected.network)
                ?.let { wifi ->
                    selected.toLocalDnsNetwork(wifi, revision, identityRevision)
                }.takeIf { revision == physical.changes.value && identityRevision == identity.changes.value }
        }

        private fun PhysicalNetworkSnapshot.toLocalDnsNetwork(
            wifi: WifiNetworkIdentityTuple,
            revision: Long,
            identityRevision: Long,
        ): LocalDnsNetwork {
            val dns = links.dnsServers.mapNotNull { it.hostAddress }
            val privateDns = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) links.privateDnsServerName else null
            val gateway =
                links.routes
                    .firstOrNull {
                        it.isDefaultRoute && it.gateway?.isAnyLocalAddress == false
                    }?.gateway
                    ?.hostAddress
            val fingerprint =
                NetworkFingerprint(
                    transport = "wifi",
                    networkValidated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                    captivePortalDetected =
                        capabilities.hasCapability(
                            NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL,
                        ),
                    privateDnsMode = privateDns ?: "system",
                    dnsServers = dns,
                    wifi = wifi.copy(gateway = gateway ?: "unknown"),
                )
            return LocalDnsNetwork(
                network,
                fingerprint.scopeKey(),
                privateDns ?: dns.joinToString(", ").ifEmpty { null },
                links.domains,
                revision,
                identityRevision,
            )
        }
    }
