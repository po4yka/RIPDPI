package com.poyka.ripdpi.service.dns

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.poyka.ripdpi.data.network.WifiNetworkIdentityTuple
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

private const val IdentityReportTimeoutMillis = 750L
private val AccessPointAddress = Regex("(?:[0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}")

internal fun localDnsWifiIdentity(
    ssid: String?,
    bssid: String?,
): WifiNetworkIdentityTuple? {
    val name =
        ssid?.trim()?.removeSurrounding("\"")?.takeUnless {
            it.isBlank() ||
                it.equals(WifiManager.UNKNOWN_SSID, true)
        }
    val validAddress =
        bssid != null && AccessPointAddress.matches(bssid) &&
            bssid != "02:00:00:00:00:00" && bssid != "00:00:00:00:00:00" && !bssid.equals("ff:ff:ff:ff:ff:ff", true)
    return if (name != null && validAddress) WifiNetworkIdentityTuple(ssid = name, bssid = bssid) else null
}

@Singleton
internal class LocalDnsWifiIdentity
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
    ) {
        private val connectivity = context.getSystemService(ConnectivityManager::class.java)
        private val revisions = MutableStateFlow(0L)
        val changes = revisions.asStateFlow()
        private val identities = mutableMapOf<Network, WifiNetworkIdentityTuple>()
        private val firstReports = mutableMapOf<Network, CountDownLatch>()
        private var callback: ConnectivityManager.NetworkCallback? = null

        @Synchronized
        fun refresh() {
            callback?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
            callback = null
            firstReports.values.forEach(CountDownLatch::countDown)
            firstReports.clear()
            identities.clear()
            revisions.value++
        }

        fun awaitFirstReport(network: Network) {
            val report =
                synchronized(this) {
                    if (get(network) == null &&
                        callback != null
                    ) {
                        firstReports.getOrPut(network) { CountDownLatch(1) }
                    } else {
                        null
                    }
                }
            if (report != null) {
                try {
                    report.await(IdentityReportTimeoutMillis, TimeUnit.MILLISECONDS)
                } finally {
                    synchronized(this) { firstReports.remove(network, report) }
                }
            }
        }

        @Synchronized
        fun get(network: Network): WifiNetworkIdentityTuple? =
            when {
                !canReadIdentity() -> {
                    if (callback != null) refresh()
                    null
                }

                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    if (callback == null) registerIdentities()
                    identities[network]
                }

                else -> {
                    legacyIdentity(network)
                }
            }

        @Suppress("DEPRECATION")
        private fun legacyIdentity(network: Network): WifiNetworkIdentityTuple? {
            if (!isSoleActiveWifi(network) ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_WIFI_STATE) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return null
            }
            val wifi = context.getSystemService(WifiManager::class.java)?.connectionInfo
            return localDnsWifiIdentity(wifi?.ssid, wifi?.bssid).takeIf { isSoleActiveWifi(network) }
        }

        private fun canReadIdentity(): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED &&
                (
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.P ||
                        context.getSystemService(LocationManager::class.java)?.isLocationEnabled == true
                )

        @Suppress("DEPRECATION")
        private fun isSoleActiveWifi(network: Network): Boolean =
            network == connectivity.activeNetwork &&
                connectivity.allNetworks
                    .filter { candidate ->
                        connectivity.getNetworkCapabilities(candidate)?.let {
                            it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                                !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                        } == true
                    }.singleOrNull() == network

        @RequiresApi(Build.VERSION_CODES.S)
        private fun registerIdentities() {
            val watcher =
                object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                    override fun onCapabilitiesChanged(
                        network: Network,
                        networkCapabilities: NetworkCapabilities,
                    ) {
                        val wifi = networkCapabilities.transportInfo as? WifiInfo
                        update(this, network, localDnsWifiIdentity(wifi?.ssid, wifi?.bssid))
                    }

                    override fun onLost(network: Network) = update(this, network, null)
                }
            val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
            try {
                connectivity.registerNetworkCallback(request, watcher)
                callback = watcher
            } catch (_: RuntimeException) {
                return
            }
        }

        @Synchronized
        private fun update(
            watcher: ConnectivityManager.NetworkCallback,
            network: Network,
            identity: WifiNetworkIdentityTuple?,
        ) {
            if (watcher !== callback) return
            firstReports.remove(network)?.countDown()
            if (identities[network] == identity) return
            if (identity == null) identities.remove(network) else identities[network] = identity
            revisions.value++
        }
    }
