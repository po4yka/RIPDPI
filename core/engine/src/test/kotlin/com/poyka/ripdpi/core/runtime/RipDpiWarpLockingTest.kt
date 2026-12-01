package com.poyka.ripdpi.core.runtime

import com.poyka.ripdpi.core.FakeRipDpiWarpBindings
import com.poyka.ripdpi.core.RelaySocketProtection
import com.poyka.ripdpi.core.ResolvedRipDpiWarpConfig
import com.poyka.ripdpi.core.ResolvedRipDpiWarpEndpoint
import com.poyka.ripdpi.core.RipDpiWarpAmneziaConfig
import com.poyka.ripdpi.core.RipDpiWarpBindings
import com.poyka.ripdpi.core.RipDpiWarpManualEndpointConfig
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.status.NativeError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList

@OptIn(ExperimentalCoroutinesApi::class)
class RipDpiWarpLockingTest {
    private val json = Json

    @Test
    fun capturedSocketProtectionReachesNativeConfiguration() =
        runTest {
            for (
            (protection, expected) in
            listOf(
                RelaySocketProtection.Inactive to "inactive",
                RelaySocketProtection.VpnRequired to "vpn_required",
            )
            ) {
                val bindings =
                    object : RipDpiWarpBindings by FakeRipDpiWarpBindings() {
                        override fun create(configJson: String): Long {
                            val payload = Json.parseToJsonElement(configJson).jsonObject
                            assertEquals(JsonPrimitive(expected), payload["socketProtection"])
                            return 1L
                        }
                    }
                assertEquals(0, RipDpiWarp(bindings).start(testWarpConfig().copy(socketProtection = protection)))
            }
        }

    @Test
    fun earlyExitClearsReadinessSignal() =
        runTest {
            val bindings =
                object : RipDpiWarpBindings by FakeRipDpiWarpBindings() {
                    override fun create(configJson: String): Long {
                        val payload = Json.parseToJsonElement(configJson).jsonObject
                        assertEquals(JsonPrimitive(1330), payload["mtu"])
                        val manual = payload.getValue("manualEndpoint").jsonObject
                        assertEquals(setOf("host", "ipv4", "ipv6", "port"), manual.keys)
                        assertEquals(JsonPrimitive(2408), manual["port"])
                        val obfuscation = payload.getValue("amnezia").jsonObject
                        assertEquals(
                            setOf(
                                "wireProfile",
                                "enabled",
                                "jc",
                                "jmin",
                                "jmax",
                                "h1",
                                "h2",
                                "h3",
                                "h4",
                                "s1",
                                "s2",
                                "s3",
                                "s4",
                                "i1",
                                "i2",
                                "i3",
                                "i4",
                                "i5",
                                "presharedKey",
                                "persistentKeepalive",
                            ),
                            obfuscation.keys,
                        )
                        return 1L
                    }
                }
            val warp = RipDpiWarp(bindings)

            assertEquals(0, warp.start(testWarpConfig()))
            assertTrue(runCatching { warp.awaitReady() }.exceptionOrNull() is NativeError.NotRunning)
        }

    @Test
    fun stopLeavesHandleOwnedUntilNativeStartReturns() =
        runTest {
            val started = CompletableDeferred<Long>()
            val startBlocker = CompletableDeferred<Unit>()
            val destroyed = CompletableDeferred<Long>()
            val bindings =
                FakeRipDpiWarpBindings().apply {
                    startedSignal = started
                    this.startBlocker = startBlocker
                    destroySignal = destroyed
                }
            val warp = RipDpiWarp(bindings)
            val config = testWarpConfig()
            val start = async { warp.start(config) }
            assertEquals(1L, started.await())

            try {
                warp.stop()
                assertFalse(destroyed.isCompleted)
                assertTrue(runCatching { warp.start(config) }.exceptionOrNull() is NativeError.AlreadyRunning)
            } finally {
                startBlocker.complete(Unit)
            }
            assertEquals(0, start.await())
            assertEquals(1L, destroyed.await())
        }

    @Test
    fun telemetryDoesNotBlockStop() =
        runTest {
            val started = CompletableDeferred<Long>()
            val startBlocker = CompletableDeferred<Unit>()
            val telemetryStarted = CompletableDeferred<Long>()
            val telemetryBlocker = CompletableDeferred<Unit>()
            val destroyed = CompletableDeferred<Long>()
            val bindings =
                FakeRipDpiWarpBindings().apply {
                    startedSignal = started
                    this.startBlocker = startBlocker
                    stopCompletesStartBlocker = true
                    telemetryStartedSignal = telemetryStarted
                    this.telemetryBlocker = telemetryBlocker
                    destroySignal = destroyed
                    telemetryJson =
                        json.encodeToString(
                            NativeRuntimeSnapshot.serializer(),
                            NativeRuntimeSnapshot(source = "warp", state = "running", health = "healthy"),
                        )
                }
            val warp = RipDpiWarp(bindings)
            val startJob = async { warp.start(testWarpConfig()) }
            assertEquals(1L, started.await())

            val telemetryJob = async { warp.pollTelemetry() }
            assertEquals(1L, telemetryStarted.await())

            val stopJob = async { warp.stop() }
            runCurrent()

            assertFalse(stopJob.isCompleted)
            assertFalse(destroyed.isCompleted)

            telemetryBlocker.complete(Unit)

            assertEquals("running", telemetryJob.await().state)
            stopJob.await()
            assertEquals(1L, destroyed.await())
            assertEquals(0, startJob.await())
        }

    @Test
    fun stopWaitsForInFlightTelemetry() =
        runTest {
            val started = CompletableDeferred<Long>()
            val startBlocker = CompletableDeferred<Unit>()
            val telemetryStarted = CompletableDeferred<Long>()
            val telemetryBlocker = CompletableDeferred<Unit>()
            val destroyed = CompletableDeferred<Long>()
            val bindings =
                FakeRipDpiWarpBindings().apply {
                    startedSignal = started
                    this.startBlocker = startBlocker
                    stopCompletesStartBlocker = true
                    telemetryStartedSignal = telemetryStarted
                    this.telemetryBlocker = telemetryBlocker
                    destroySignal = destroyed
                    telemetryJson =
                        json.encodeToString(
                            NativeRuntimeSnapshot.serializer(),
                            NativeRuntimeSnapshot(source = "warp", state = "running", health = "healthy"),
                        )
                }
            val warp = RipDpiWarp(bindings)
            val startJob = async { warp.start(testWarpConfig()) }
            assertEquals(1L, started.await())

            val telemetryJob = async { warp.pollTelemetry() }
            assertEquals(1L, telemetryStarted.await())

            val stopJob = async { warp.stop() }
            runCurrent()

            assertFalse(stopJob.isCompleted)
            assertFalse(destroyed.isCompleted)

            telemetryBlocker.complete(Unit)

            telemetryJob.await()
            stopJob.await()
            assertEquals(1L, destroyed.await())
            assertEquals(0, startJob.await())
        }

    @Test
    fun telemetryReservationsOverlap() =
        runTest {
            val firstEnteredSignal = CompletableDeferred<Long>()
            val secondEnteredSignal = CompletableDeferred<Long>()
            val bindings =
                OverlappingWarpBindings().apply {
                    telemetryJson =
                        json.encodeToString(
                            NativeRuntimeSnapshot.serializer(),
                            NativeRuntimeSnapshot(source = "warp", state = "running", health = "healthy"),
                        )
                    telemetryEnteredSignals += firstEnteredSignal
                    telemetryEnteredSignals += secondEnteredSignal
                }
            val warp = RipDpiWarp(bindings)
            val startJob = async { warp.start(testWarpConfig()) }
            assertEquals(1L, bindings.started.await())

            val firstTelemetry = async { warp.pollTelemetry() }
            val secondTelemetry = async { warp.pollTelemetry() }

            // Both telemetry JNI calls enter while the other is still blocked:
            // pollTelemetry holds a reservation, not the exclusive section.
            assertEquals(1L, firstEnteredSignal.await())
            assertEquals(1L, secondEnteredSignal.await())

            bindings.telemetryBlocker.complete(Unit)
            assertEquals("running", firstTelemetry.await().state)
            assertEquals("running", secondTelemetry.await().state)

            warp.stop()
            assertEquals(0, startJob.await())
        }

    @Test
    fun cancelledTelemetryReleasesReservationForStop() =
        runTest {
            val started = CompletableDeferred<Long>()
            val startBlocker = CompletableDeferred<Unit>()
            val telemetryStarted = CompletableDeferred<Long>()
            val telemetryBlocker = CompletableDeferred<Unit>()
            val destroyed = CompletableDeferred<Long>()
            val bindings =
                FakeRipDpiWarpBindings().apply {
                    startedSignal = started
                    this.startBlocker = startBlocker
                    stopCompletesStartBlocker = true
                    telemetryStartedSignal = telemetryStarted
                    this.telemetryBlocker = telemetryBlocker
                    destroySignal = destroyed
                }
            val warp = RipDpiWarp(bindings)
            val startJob = async { warp.start(testWarpConfig()) }
            assertEquals(1L, started.await())

            // Cancel the telemetry caller while its reservation is in flight.
            val telemetryJob = async { warp.pollTelemetry() }
            assertEquals(1L, telemetryStarted.await())
            telemetryJob.cancel()
            telemetryBlocker.complete(Unit)
            telemetryJob.join()

            // The reservation was released despite cancellation, so stop drains
            // and retires the handle instead of wedging.
            warp.stop()
            assertEquals(1L, destroyed.await())
            assertEquals(0, startJob.await())
        }

    private fun testWarpConfig(): ResolvedRipDpiWarpConfig =
        ResolvedRipDpiWarpConfig(
            enabled = true,
            profileId = "warp-profile",
            accountKind = "zero-trust",
            deviceId = "device-id",
            accessToken = "",
            privateKey = "private-key",
            publicKey = "public-key",
            peerPublicKey = "peer-public-key",
            endpoint =
                ResolvedRipDpiWarpEndpoint(
                    host = "warp.example.test",
                    ipv4 = "203.0.113.10",
                    port = 2408,
                ),
            routeMode = "full",
            routeHosts = "",
            builtInRulesEnabled = true,
            endpointSelectionMode = "manual",
            manualEndpoint = RipDpiWarpManualEndpointConfig(),
            scannerEnabled = false,
            scannerParallelism = 1,
            scannerMaxRttMs = 1_000,
            amnezia = RipDpiWarpAmneziaConfig(),
            localSocksHost = "127.0.0.1",
            localSocksPort = 1080,
        )

    /**
     * Warp binding fake whose `start` blocks until `stop`, and whose
     * `pollTelemetry` completes the next queued [telemetryEnteredSignals] entry
     * so two concurrent telemetry reservations can be observed entering the JNI
     * surface at the same time.
     */
    private class OverlappingWarpBindings : RipDpiWarpBindings {
        val started = CompletableDeferred<Long>()
        val startBlocker = CompletableDeferred<Unit>()
        val telemetryBlocker = CompletableDeferred<Unit>()
        val telemetryEnteredSignals = ConcurrentLinkedQueue<CompletableDeferred<Long>>()
        val destroyedHandles = CopyOnWriteArrayList<Long>()

        @Volatile var telemetryJson: String? = null

        override fun create(configJson: String): Long = 1L

        override fun start(handle: Long): Int {
            started.complete(handle)
            runBlocking { startBlocker.await() }
            return 0
        }

        override fun stop(handle: Long) {
            startBlocker.complete(Unit)
        }

        override fun pollTelemetry(handle: Long): String? {
            telemetryEnteredSignals.poll()?.complete(handle)
            runBlocking { telemetryBlocker.await() }
            return telemetryJson
        }

        override fun destroy(handle: Long) {
            destroyedHandles += handle
        }
    }
}
