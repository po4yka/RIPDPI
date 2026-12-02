package com.poyka.ripdpi.service.dns

import android.content.Context
import android.net.Network
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalNetworkDnsRulesTest {
    private val network = ShadowNetwork.newInstance(17)
    private val home = LocalDnsNetwork(network, "selected-hash", "192.0.2.53", "home.arpa", 1L, 1L)
    private val selection =
        object : LocalDnsSelection {
            override val changes = MutableStateFlow(Unit)

            @Volatile var selected: LocalDnsNetwork? = home

            var redactedWifi = false

            override fun wifiAvailable(): Boolean = selected != null || redactedWifi

            override fun current(waitForIdentity: Boolean): LocalDnsNetwork? = selected

            override fun refresh() = Unit
        }
    private val prefs =
        RuntimeEnvironment.getApplication().getSharedPreferences(
            "test-local-dns",
            Context.MODE_PRIVATE,
        )

    @Test
    fun `connected Wi-Fi can request permission before its identity is available`() =
        runTest {
            selection.selected = null
            selection.redactedWifi = true
            val rules = AndroidLocalNetworkDnsRules(selection, prefs, { _, _ -> error("no DNS lookup expected") })
            val state = rules.state.first()
            assertTrue(state.wifiAvailable)
            assertNull(state.scopeKey)
            assertFalse(state.enabled)
        }

    @Test
    fun `only the selected Wi-Fi resolves the name and only its key survives restart`() =
        runTest {
            prefs.edit().clear().commit()
            val calls = AtomicInteger()
            val resolve = { selected: Network, host: String ->
                calls.incrementAndGet()
                assertEquals(network, selected)
                assertEquals("printer", host)
                arrayOf("192.0.2.40", "2001:db8::40")
            }
            val rules = AndroidLocalNetworkDnsRules(selection, prefs, resolve)
            assertFalse(rules.state.first().enabled)
            assertTrue(rules.resolveLocalNetworkHost("printer").isEmpty())
            rules.setEnabled(home.scopeKey, true)
            val restarted = AndroidLocalNetworkDnsRules(selection, prefs, resolve)
            assertEquals("192.0.2.53", restarted.state.first().resolver)
            assertArrayEquals(arrayOf("192.0.2.40", "2001:db8::40"), restarted.resolveLocalNetworkHost("printer"))
            assertEquals(listOf(setOf(home.scopeKey)), prefs.all.values.toList())
            selection.selected = null
            assertTrue(restarted.resolveLocalNetworkHost("printer").isEmpty())
            assertNull(restarted.state.first().scopeKey)
            selection.selected = home.copy(scopeKey = "second-network")
            restarted.setEnabled(home.scopeKey, true)
            assertFalse(restarted.state.first().enabled)
            assertTrue(restarted.resolveLocalNetworkHost("printer").isEmpty())
            assertEquals(1, calls.get())
        }

    @Test
    fun `old answers are discarded after handover or revoking a rule during lookup`() =
        runTest {
            prefs.edit().clear().commit()
            lateinit var rules: AndroidLocalNetworkDnsRules
            var invalidate: () -> Unit = { selection.selected = home.copy(physicalRevision = 2L) }
            rules =
                AndroidLocalNetworkDnsRules(selection, prefs, { _, _ ->
                    invalidate()
                    arrayOf("192.0.2.4")
                })
            rules.setEnabled(home.scopeKey, true)
            assertTrue(rules.resolveLocalNetworkHost("printer").isEmpty())
            invalidate = { kotlinx.coroutines.runBlocking { rules.setEnabled(home.scopeKey, false) } }
            assertTrue(rules.resolveLocalNetworkHost("printer").isEmpty())
            invalidate = { error("disabled rule reached DNS") }
            assertTrue(rules.resolveLocalNetworkHost("printer").isEmpty())
        }

    @Test
    fun `a stalled platform lookup returns within budget`() =
        runTest {
            prefs.edit().clear().commit()
            val entered = CountDownLatch(1)
            val unblock = CountDownLatch(1)
            val rules =
                AndroidLocalNetworkDnsRules(selection, prefs, { _, _ ->
                    entered.countDown()
                    unblock.await(5, TimeUnit.SECONDS)
                    arrayOf("192.0.2.8")
                }, timeoutMillis = 200)
            rules.setEnabled(home.scopeKey, true)
            try {
                assertTrue(rules.resolveLocalNetworkHost("printer").isEmpty())
                assertEquals(0L, entered.count)
            } finally {
                unblock.countDown()
            }
        }

    @Test
    fun `redacted Wi-Fi identities cannot select a network`() {
        assertNull(localDnsWifiIdentity("<unknown ssid>", "00:11:22:33:44:55"))
        assertNull(localDnsWifiIdentity("home", "02:00:00:00:00:00"))
        assertNull(localDnsWifiIdentity("home", null))
        assertEquals("home", localDnsWifiIdentity("\"home\"", "00:11:22:33:44:55")?.ssid)
    }
}
