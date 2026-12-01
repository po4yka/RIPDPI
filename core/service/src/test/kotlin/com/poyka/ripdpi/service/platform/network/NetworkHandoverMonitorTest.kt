package com.poyka.ripdpi.service.platform.network

import com.poyka.ripdpi.data.network.CellularNetworkIdentityTuple
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.network.WifiNetworkIdentityTuple
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NetworkHandoverMonitorTest {
    @Test
    fun `callback bursts collapse into one actionable handover after debounce`() =
        runTest {
            val signals = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
            var currentFingerprint: NetworkFingerprint? = wifiFingerprint(dnsServer = "1.1.1.1")
            val events = mutableListOf<NetworkHandoverEvent>()
            val job =
                backgroundScope.launch {
                    observeNetworkHandoverEvents(
                        signals = signals,
                        captureFingerprint = { currentFingerprint },
                        debounceMs = 2_000L,
                        clock = { testScheduler.currentTime },
                    ).toList(events)
                }

            runCurrent()
            currentFingerprint = cellularFingerprint()
            repeat(3) { signals.emit(Unit) }
            runCurrent()

            assertTrue(events.isEmpty())

            testScheduler.advanceTimeBy(1_999L)
            runCurrent()
            assertTrue(events.isEmpty())

            testScheduler.advanceTimeBy(1L)
            runCurrent()

            assertEquals(1, events.size)
            assertEquals("transport_switch", events.single().classification)
            assertTrue(events.single().isActionable)
            assertEquals(testScheduler.currentTime, events.single().occurredAt)

            job.cancel()
        }

    @Test
    fun `monitor classifies link refresh and connectivity loss separately`() =
        runTest {
            val signals = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
            var currentFingerprint: NetworkFingerprint? = wifiFingerprint(dnsServer = "1.1.1.1")
            val events = mutableListOf<NetworkHandoverEvent>()
            val job =
                backgroundScope.launch {
                    observeNetworkHandoverEvents(
                        signals = signals,
                        captureFingerprint = { currentFingerprint },
                        debounceMs = 0L,
                        clock = { testScheduler.currentTime },
                    ).toList(events)
                }

            runCurrent()
            currentFingerprint = wifiFingerprint(dnsServer = "8.8.8.8")
            signals.emit(Unit)
            runCurrent()

            currentFingerprint = null
            signals.emit(Unit)
            runCurrent()

            assertEquals(listOf("link_refresh", "connectivity_loss"), events.map(NetworkHandoverEvent::classification))
            assertTrue(events.first().isActionable)
            assertFalse(events.last().isActionable)

            job.cancel()
        }

    @Test
    fun `network restoration after debounced loss emits actionable restore`() =
        runTest {
            val signals = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
            var currentFingerprint: NetworkFingerprint? = wifiFingerprint(dnsServer = "1.1.1.1")
            val events = mutableListOf<NetworkHandoverEvent>()
            val job =
                backgroundScope.launch {
                    observeNetworkHandoverEvents(
                        signals = signals,
                        captureFingerprint = { currentFingerprint },
                        debounceMs = 2_000L,
                        clock = { testScheduler.currentTime },
                    ).toList(events)
                }

            runCurrent()
            currentFingerprint = null
            signals.emit(Unit)
            testScheduler.advanceTimeBy(2_000L)
            runCurrent()

            currentFingerprint = cellularFingerprint()
            signals.emit(Unit)
            testScheduler.advanceTimeBy(2_000L)
            runCurrent()

            assertEquals(listOf("connectivity_loss", "connectivity_restore"), events.map { it.classification })
            assertFalse(events.first().isActionable)
            assertTrue(events.last().isActionable)
            assertEquals(null, events.last().previousFingerprint)
            assertEquals(currentFingerprint, events.last().currentFingerprint)

            job.cancel()
        }

    @Test
    fun `initial callback for an unchanged network emits no restore`() =
        runTest {
            val signals = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
            val fingerprint = wifiFingerprint(dnsServer = "1.1.1.1")
            val events = mutableListOf<NetworkHandoverEvent>()
            val job =
                backgroundScope.launch {
                    observeNetworkHandoverEvents(
                        signals = signals,
                        captureFingerprint = { fingerprint },
                        debounceMs = 2_000L,
                        clock = { testScheduler.currentTime },
                    ).toList(events)
                }

            runCurrent()
            signals.emit(Unit)
            testScheduler.advanceTimeBy(2_000L)
            runCurrent()

            assertTrue(events.isEmpty())
            job.cancel()
        }

    @Test
    fun `binder token loss alone does not restart an unchanged physical network`() =
        runTest {
            val signals = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
            val physical = wifiFingerprint(dnsServer = "1.1.1.1")
            var currentFingerprint: NetworkFingerprint? = physical.copy(directDnsUnderlayGeneration = 17L)
            val events = mutableListOf<NetworkHandoverEvent>()
            val job =
                backgroundScope.launch {
                    observeNetworkHandoverEvents(
                        signals = signals,
                        captureFingerprint = { currentFingerprint },
                        debounceMs = 2_000L,
                        clock = { testScheduler.currentTime },
                    ).toList(events)
                }

            runCurrent()
            currentFingerprint = physical
            signals.emit(Unit)
            testScheduler.advanceTimeBy(2_000L)
            runCurrent()

            assertTrue(events.isEmpty())
            job.cancel()
        }

    @Test
    fun `physical changes remain actionable during binder token acquisition and loss`() {
        val physical = wifiFingerprint(dnsServer = "1.1.1.1")
        val changes =
            listOf(
                physical.copy(networkValidated = false),
                physical.copy(captivePortalDetected = true),
                physical.copy(dnsServers = listOf("8.8.8.8")),
                physical.copy(privateDnsMode = "custom"),
                physical.copy(metered = true),
                physical.copy(wifi = physical.wifi?.copy(gateway = "192.0.2.2")),
            )
        for ((beforeToken, afterToken) in listOf(null to 17L, 17L to null)) {
            val before = physical.copy(directDnsUnderlayGeneration = beforeToken)
            assertEquals(null, classifyNetworkHandover(before, physical.copy(directDnsUnderlayGeneration = afterToken)))
            changes.forEach { changed ->
                assertEquals(
                    "link_refresh",
                    classifyNetworkHandover(before, changed.copy(directDnsUnderlayGeneration = afterToken)),
                )
            }
            assertEquals(
                "transport_switch",
                classifyNetworkHandover(before, cellularFingerprint().copy(directDnsUnderlayGeneration = afterToken)),
            )
            assertEquals("connectivity_loss", classifyNetworkHandover(before, null))
            assertEquals("connectivity_restore", classifyNetworkHandover(null, before))
        }
        assertEquals(
            "link_refresh",
            classifyNetworkHandover(
                physical.copy(directDnsUnderlayGeneration = 17L),
                physical.copy(directDnsUnderlayGeneration = 18L),
            ),
        )
    }

    private fun wifiFingerprint(dnsServer: String): NetworkFingerprint =
        NetworkFingerprint(
            transport = "wifi",
            networkValidated = true,
            captivePortalDetected = false,
            privateDnsMode = "system",
            dnsServers = listOf(dnsServer),
            wifi =
                WifiNetworkIdentityTuple(
                    ssid = "ripdpi-lab",
                    bssid = "aa:bb:cc:dd:ee:ff",
                    gateway = "192.0.2.1",
                ),
        )

    private fun cellularFingerprint(): NetworkFingerprint =
        NetworkFingerprint(
            transport = "cellular",
            networkValidated = true,
            captivePortalDetected = false,
            privateDnsMode = "system",
            dnsServers = listOf("1.1.1.1"),
            cellular =
                CellularNetworkIdentityTuple(
                    operatorCode = "25001",
                    simOperatorCode = "25001",
                    carrierId = 1,
                    dataNetworkType = "lte",
                    roaming = false,
                ),
        )
}
