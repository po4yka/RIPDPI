package com.poyka.ripdpi.service.dns

import android.Manifest
import android.content.Context
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalDnsWifiIdentityTest {
    @Test
    fun `permission grant exposes only the matching network and stale callbacks cannot restore a revoked identity`() {
        val app = RuntimeEnvironment.getApplication()
        val manager = shadowOf(app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val reader = LocalDnsWifiIdentity(app)
        val home = ShadowNetwork.newInstance(18)
        val other = ShadowNetwork.newInstance(19)
        assertNull(reader.get(home))

        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        reader.refresh()
        val initial = manager.networkCallbacks.toSet()
        assertNull(reader.get(home))
        val callback = (manager.networkCallbacks - initial).single()
        val wifi =
            WifiInfo
                .Builder()
                .setSsid("home".toByteArray())
                .setBssid("00:11:22:33:44:55")
                .build()
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(capabilities).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        shadowOf(capabilities).setTransportInfo(wifi)
        callback.onCapabilitiesChanged(home, capabilities)
        assertEquals("home", reader.get(home)?.ssid)
        assertNull(reader.get(other))

        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        assertNull(reader.get(home))
        callback.onCapabilitiesChanged(home, capabilities)
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        assertNull(reader.get(home))
        reader.refresh()
    }
}
