package com.poyka.ripdpi.core.runtime

import com.poyka.ripdpi.core.FakeRipDpiProxyBindings
import com.poyka.ripdpi.core.FakeRipDpiRelayBindings
import com.poyka.ripdpi.core.FakeRipDpiWarpBindings
import com.poyka.ripdpi.core.FakeTun2SocksBindings
import com.poyka.ripdpi.core.RipDpiListenConfig
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.core.Tun2SocksConfig
import com.poyka.ripdpi.core.TunForwardingEvidence
import com.poyka.ripdpi.data.NativeRuntimeEvent
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.TunnelStats
import com.poyka.ripdpi.data.status.NativeError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class NativeBridgeWrappersTest {
    private val json = Json

    @Test
    fun proxyWrapperCreatesStartsStopsAndDestroysSession() =
        runTest {
            val bindings = FakeRipDpiProxyBindings()
            val proxy = RipDpiProxy(bindings)

            val exitCode = proxy.startProxy(RipDpiProxyUIPreferences(listen = RipDpiListenConfig(port = 1081)))

            assertEquals(0, exitCode)
            assertTrue(bindings.lastCreatePayload?.contains("\"kind\":\"ui\"") == true)
            assertEquals(1L, bindings.lastStartedHandle)
            assertEquals(1L, bindings.lastDestroyedHandle)
        }

    @Test
    fun proxyWrapperRejectsDuplicateStartWhileRunning() =
        runTest {
            val blocker = CompletableDeferred<Unit>()
            val startedSignal = CompletableDeferred<Long>()
            val bindings =
                FakeRipDpiProxyBindings().apply {
                    this.startedSignal = startedSignal
                    startBlocker = blocker
                }
            val proxy = RipDpiProxy(bindings)

            val firstStart =
                async {
                    proxy.startProxy(RipDpiProxyUIPreferences(listen = RipDpiListenConfig(port = 1082)))
                }

            assertEquals(1L, startedSignal.await())

            val error =
                runCatching {
                    proxy.startProxy(RipDpiProxyUIPreferences(listen = RipDpiListenConfig(port = 1083)))
                }.exceptionOrNull()

            assertTrue(error is NativeError.AlreadyRunning)

            blocker.complete(Unit)
            assertEquals(0, firstStart.await())
            assertEquals(1L, bindings.lastDestroyedHandle)
        }

    @Test
    fun proxyWrapperAwaitReadyCompletesAfterRuntimeReadyEventAppears() =
        runTest {
            val bindings = FakeRipDpiProxyBindings()
            val proxy = RipDpiProxy(bindings)
            armRuntime(proxy)

            bindings.telemetryJson =
                json.encodeToString(
                    NativeRuntimeSnapshot.serializer(),
                    NativeRuntimeSnapshot(
                        source = "proxy",
                        state = "running",
                        health = "healthy",
                        nativeEvents =
                            listOf(
                                NativeRuntimeEvent(
                                    source = "proxy",
                                    level = "info",
                                    message = "listener started",
                                    createdAt = 1L,
                                    kind = "runtime_ready",
                                ),
                            ),
                    ),
                )

            val telemetry = proxy.pollTelemetry()
            assertEquals("running", telemetry.state)
            assertEquals("runtime_ready", telemetry.nativeEvents.single().kind)
            withContext(Dispatchers.Default) {
                proxy.awaitReady()
            }
        }

    @Test
    fun proxyWrapperAwaitReadyPropagatesNativeStartFailure() =
        runTest {
            val bindings = FakeRipDpiProxyBindings()
            val proxy = RipDpiProxy(bindings)
            val startupSignal = armRuntime(proxy)
            startupSignal.completeExceptionally(IOException("proxy boom"))

            val error = runCatching { proxy.awaitReady() }.exceptionOrNull()

            assertTrue(error is IOException)
        }

    @Test
    fun proxyWrapperAwaitReadyIgnoresRunningTelemetryWithoutRuntimeReadyEvent() =
        runTest {
            val bindings =
                FakeRipDpiProxyBindings().apply {
                    telemetryJson =
                        json.encodeToString(
                            NativeRuntimeSnapshot.serializer(),
                            NativeRuntimeSnapshot(source = "proxy", state = "running", health = "healthy"),
                        )
                }
            val proxy = RipDpiProxy(bindings)
            armRuntime(proxy)

            val error =
                runCatching {
                    withContext(Dispatchers.Default) {
                        proxy.awaitReady(timeoutMillis = 100)
                    }
                }.exceptionOrNull()

            assertTrue(error is IllegalStateException)
        }

    @Test
    fun proxyWrapperDestroysSessionWhenNativeStartFails() =
        runTest {
            val bindings =
                FakeRipDpiProxyBindings().apply {
                    startFailure = IOException("proxy boom")
                }
            val proxy = RipDpiProxy(bindings)

            val error =
                runCatching {
                    proxy.startProxy(RipDpiProxyUIPreferences(listen = RipDpiListenConfig(port = 1084)))
                }.exceptionOrNull()

            assertTrue(error is IOException)
            assertEquals(1L, bindings.lastDestroyedHandle)
        }

    @Test
    fun proxyWrapperRejectsStopWhenIdle() =
        runTest {
            val proxy = RipDpiProxy(FakeRipDpiProxyBindings())

            val error =
                runCatching {
                    proxy.stopProxy()
                }.exceptionOrNull()

            assertTrue(error is NativeError.NotRunning)
            assertTrue(error is IllegalStateException)
        }

    @Test
    fun proxyWrapperRejectsMissingNativeSessionHandle() =
        runTest {
            val proxy =
                RipDpiProxy(
                    FakeRipDpiProxyBindings().apply {
                        createdHandle = 0L
                    },
                )

            val error =
                runCatching {
                    proxy.startProxy(RipDpiProxyUIPreferences(listen = RipDpiListenConfig(port = 1085)))
                }.exceptionOrNull()

            assertTrue(error is NativeError.SessionCreationFailed)
        }

    @Test
    fun proxyWrapperParsesTelemetrySnapshot() =
        runTest {
            val blocker = CompletableDeferred<Unit>()
            val startedSignal = CompletableDeferred<Long>()
            val bindings =
                FakeRipDpiProxyBindings().apply {
                    this.startedSignal = startedSignal
                    startBlocker = blocker
                    telemetryJson =
                        json.encodeToString(
                            NativeRuntimeSnapshot.serializer(),
                            NativeRuntimeSnapshot(
                                source = "proxy",
                                state = "running",
                                health = "healthy",
                                activeSessions = 2,
                                totalSessions = 5,
                                routeChanges = 3,
                                lastRouteGroup = 1,
                                listenerAddress = "127.0.0.1:1080",
                                lastTarget = "203.0.113.5:443",
                                autolearnEnabled = true,
                                learnedHostCount = 2,
                                penalizedHostCount = 1,
                                lastAutolearnHost = "example.org",
                                lastAutolearnGroup = 1,
                                lastAutolearnAction = "group_penalized",
                                nativeEvents =
                                    listOf(
                                        NativeRuntimeEvent(
                                            source = "proxy",
                                            level = "info",
                                            message = "accepted",
                                            createdAt = 1L,
                                            kind = "runtime_ready",
                                        ),
                                    ),
                                capturedAt = 2L,
                            ),
                        )
                }
            val proxy = RipDpiProxy(bindings)

            val start =
                async {
                    proxy.startProxy(RipDpiProxyUIPreferences(listen = RipDpiListenConfig(port = 1081)))
                }
            assertEquals(1L, startedSignal.await())
            val telemetry = proxy.pollTelemetry()

            assertEquals("running", telemetry.state)
            assertEquals(2L, telemetry.activeSessions)
            assertEquals("203.0.113.5:443", telemetry.lastTarget)
            assertTrue(telemetry.autolearnEnabled)
            assertEquals(2, telemetry.learnedHostCount)
            assertEquals("group_penalized", telemetry.lastAutolearnAction)
            assertEquals(1, telemetry.nativeEvents.size)
            blocker.complete(Unit)
            assertEquals(0, start.await())
        }

    @Test
    fun proxyWrapperReturnsIdleTelemetryWhenNativePayloadIsBlank() =
        runTest {
            val blocker = CompletableDeferred<Unit>()
            val startedSignal = CompletableDeferred<Long>()
            val bindings =
                FakeRipDpiProxyBindings().apply {
                    this.startedSignal = startedSignal
                    startBlocker = blocker
                    telemetryJson = "   "
                }
            val proxy = RipDpiProxy(bindings)

            val start =
                async {
                    proxy.startProxy(RipDpiProxyUIPreferences(listen = RipDpiListenConfig(port = 1081)))
                }
            assertEquals(1L, startedSignal.await())

            val telemetry = proxy.pollTelemetry()

            assertEquals("idle", telemetry.state)
            assertTrue(telemetry.nativeEvents.isEmpty())
            blocker.complete(Unit)
            assertEquals(0, start.await())
        }

    @Test
    fun relayWrapperAwaitReadyCompletesAfterRuntimeReadyEventAppears() =
        runTest {
            val bindings = FakeRipDpiRelayBindings()
            val relay = RipDpiRelay(bindings)
            armRuntime(relay)
            bindings.telemetryJson =
                json.encodeToString(
                    NativeRuntimeSnapshot.serializer(),
                    NativeRuntimeSnapshot(
                        source = "relay",
                        state = "running",
                        health = "healthy",
                        nativeEvents =
                            listOf(
                                NativeRuntimeEvent(
                                    source = "relay",
                                    level = "info",
                                    message = "listener started",
                                    createdAt = 1L,
                                    kind = "runtime_ready",
                                ),
                            ),
                    ),
                )

            val telemetry = relay.pollTelemetry()
            assertEquals("running", telemetry.state)
            assertEquals("runtime_ready", telemetry.nativeEvents.single().kind)
            withContext(Dispatchers.Default) {
                relay.awaitReady()
            }
        }

    @Test
    fun relayWrapperAwaitReadyIgnoresRunningTelemetryWithoutRuntimeReadyEvent() =
        runTest {
            val bindings =
                FakeRipDpiRelayBindings().apply {
                    telemetryJson =
                        json.encodeToString(
                            NativeRuntimeSnapshot.serializer(),
                            NativeRuntimeSnapshot(source = "relay", state = "running", health = "healthy"),
                        )
                }
            val relay = RipDpiRelay(bindings)
            armRuntime(relay)
            val error =
                runCatching {
                    withContext(Dispatchers.Default) {
                        relay.awaitReady(timeoutMillis = 100)
                    }
                }.exceptionOrNull()

            assertTrue(error is IllegalStateException)
        }

    @Test
    fun warpWrapperAwaitReadyCompletesAfterRuntimeReadyEventAppears() =
        runTest {
            val bindings = FakeRipDpiWarpBindings()
            val warp = RipDpiWarp(bindings)
            armRuntime(warp)
            bindings.telemetryJson =
                json.encodeToString(
                    NativeRuntimeSnapshot.serializer(),
                    NativeRuntimeSnapshot(
                        source = "warp",
                        state = "running",
                        health = "healthy",
                        nativeEvents =
                            listOf(
                                NativeRuntimeEvent(
                                    source = "warp",
                                    level = "info",
                                    message = "listener started",
                                    createdAt = 1L,
                                    kind = "runtime_ready",
                                ),
                            ),
                    ),
                )

            val telemetry = warp.pollTelemetry()
            assertEquals("running", telemetry.state)
            assertEquals("runtime_ready", telemetry.nativeEvents.single().kind)
            withContext(Dispatchers.Default) {
                warp.awaitReady()
            }
        }

    @Test
    fun warpWrapperAwaitReadyIgnoresRunningTelemetryWithoutRuntimeReadyEvent() =
        runTest {
            val bindings =
                FakeRipDpiWarpBindings().apply {
                    telemetryJson =
                        json.encodeToString(
                            NativeRuntimeSnapshot.serializer(),
                            NativeRuntimeSnapshot(source = "warp", state = "running", health = "healthy"),
                        )
                }
            val warp = RipDpiWarp(bindings)
            armRuntime(warp)
            val error =
                runCatching {
                    withContext(Dispatchers.Default) {
                        warp.awaitReady(timeoutMillis = 100)
                    }
                }.exceptionOrNull()

            assertTrue(error is IllegalStateException)
        }

    @Test
    fun tunnelWrapperUsesBindingsAndMapsStats() =
        runTest {
            val bindings =
                FakeTun2SocksBindings().apply {
                    nativeStats = longArrayOf(1L, 2L, 3L, 4L)
                }
            val tunnel = Tun2SocksTunnel(bindings)

            assertEquals(TunnelStats(), tunnel.stats())

            tunnel.start(Tun2SocksConfig(socks5Port = 1080), tunFd = 42)
            assertEquals(42, bindings.lastStartTunFd)
            assertEquals(1L, bindings.lastStartHandle)

            val stats = tunnel.stats()
            assertEquals(1L, stats.txPackets)
            assertEquals(4L, stats.rxBytes)

            tunnel.stop()
            assertEquals(1L, bindings.lastStopHandle)
            assertEquals(1L, bindings.lastDestroyedHandle)
        }

    @Test
    fun tunnelWrapperDestroysSessionWhenNativeStartFails() =
        runTest {
            val bindings =
                FakeTun2SocksBindings().apply {
                    startFailure = IOException("boom")
                }
            val tunnel = Tun2SocksTunnel(bindings)

            val error =
                runCatching {
                    tunnel.start(Tun2SocksConfig(socks5Port = 1080), tunFd = 77)
                }.exceptionOrNull()

            assertTrue(error is IOException)
            assertEquals(1L, bindings.lastDestroyedHandle)
        }

    @Test
    fun tunnelWrapperRejectsMissingNativeSessionHandle() =
        runTest {
            val tunnel =
                Tun2SocksTunnel(
                    FakeTun2SocksBindings().apply {
                        createdHandle = 0L
                    },
                )

            val error =
                runCatching {
                    tunnel.start(Tun2SocksConfig(socks5Port = 1080), tunFd = 88)
                }.exceptionOrNull()

            assertTrue(error is NativeError.SessionCreationFailed)
        }

    @Test
    fun tunnelWrapperFailsClosedWhenUidAttributionRegistrationFails() =
        runTest {
            val bindings =
                FakeTun2SocksBindings().apply {
                    flowAttributionTokenResult = 0L
                }
            val tunnel = Tun2SocksTunnel(bindings)

            val error =
                runCatching {
                    tunnel.start(
                        Tun2SocksConfig(
                            socks5Port = 1080,
                            uidPolicyMode = "allowlist",
                            uidPolicyUids = listOf(10123),
                        ),
                        tunFd = 89,
                        flowAttributionBridge = Any(),
                    )
                }.exceptionOrNull()

            assertTrue(error is NativeError.SessionCreationFailed)
            assertEquals(null, bindings.lastStartHandle)
            assertEquals(null, bindings.lastStopHandle)
            assertEquals(1L, bindings.lastDestroyedHandle)
        }

    @Test
    fun tunnelWrapperRejectsEnforcingUidPolicyWithoutAttributionBridge() =
        runTest {
            val bindings = FakeTun2SocksBindings()
            val tunnel = Tun2SocksTunnel(bindings)

            val error =
                runCatching {
                    tunnel.start(
                        Tun2SocksConfig(
                            socks5Port = 1080,
                            uidPolicyMode = "denylist",
                            uidPolicyUids = listOf(10123),
                        ),
                        tunFd = 90,
                    )
                }.exceptionOrNull()

            assertTrue(error is NativeError.SessionCreationFailed)
            assertEquals(null, bindings.lastStartHandle)
            assertEquals(1L, bindings.lastDestroyedHandle)
        }

    @Test
    fun tunnelWrapperPropagatesNativeStatsFailure() =
        runTest {
            val bindings =
                FakeTun2SocksBindings().apply {
                    statsFailure = IOException("stats boom")
                }
            val tunnel = Tun2SocksTunnel(bindings)

            tunnel.start(Tun2SocksConfig(socks5Port = 1080), tunFd = 12)

            val error = runCatching { tunnel.stats() }.exceptionOrNull()

            assertTrue(error is IOException)
            tunnel.stop()
            assertEquals(1L, bindings.lastDestroyedHandle)
        }

    @Test
    fun tunnelWrapperParsesForwardingEvidence() =
        runTest {
            val bindings =
                FakeTun2SocksBindings().apply {
                    forwardingEvidenceJson =
                        json.encodeToString(
                            TunForwardingEvidence.serializer(),
                            TunForwardingEvidence(
                                tunReadPackets = 3,
                                tunReadBytes = 300,
                                tunWritePackets = 2,
                                tunWriteBytes = 180,
                                tunReadErrors = 1,
                                tunWriteErrors = 2,
                                tunParseFailures = 4,
                                tunPolicyDrops = 5,
                                tunInterceptorDrops = 6,
                                tunQueueDrops = 7,
                                firstTunWriteAtEpochMs = 10,
                                lastTunWriteAtEpochMs = 20,
                            ),
                        )
                }
            val tunnel = Tun2SocksTunnel(bindings)

            assertEquals(TunForwardingEvidence(), tunnel.forwardingEvidence())

            tunnel.start(Tun2SocksConfig(socks5Port = 1080), tunFd = 12)
            val evidence = tunnel.forwardingEvidence()

            assertEquals(3L, evidence.tunReadPackets)
            assertEquals(180L, evidence.tunWriteBytes)
            assertEquals(4L, evidence.tunParseFailures)
            assertEquals(7L, evidence.tunQueueDrops)
            assertEquals(10L, evidence.firstTunWriteAtEpochMs)
            assertEquals(20L, evidence.lastTunWriteAtEpochMs)
            assertEquals(0L, evidence.socksPayloadReturns)
            assertEquals(listOf(1L), bindings.forwardingEvidenceHandles)
            bindings.forwardingEvidenceJson = """{"socksPayloadReturns":8}"""
            assertEquals(8L, tunnel.forwardingEvidence().socksPayloadReturns)
            tunnel.stop()
        }

    @Test
    fun tunnelWrapperReturnsZeroForwardingEvidenceWhenNativePayloadIsBlank() =
        runTest {
            val bindings =
                FakeTun2SocksBindings().apply {
                    forwardingEvidenceJson = ""
                }
            val tunnel = Tun2SocksTunnel(bindings)

            tunnel.start(Tun2SocksConfig(socks5Port = 1080), tunFd = 22)
            val evidence = tunnel.forwardingEvidence()

            assertEquals(TunForwardingEvidence(), evidence)
            tunnel.stop()
        }

    @Test
    fun tunnelWrapperParsesTelemetrySnapshot() =
        runTest {
            val bindings =
                FakeTun2SocksBindings().apply {
                    telemetryJson =
                        json.encodeToString(
                            NativeRuntimeSnapshot.serializer(),
                            NativeRuntimeSnapshot(
                                source = "tunnel",
                                state = "running",
                                health = "healthy",
                                activeSessions = 1,
                                totalSessions = 1,
                                tunnelStats = TunnelStats(txPackets = 7, rxBytes = 99),
                                nativeEvents =
                                    listOf(
                                        NativeRuntimeEvent(
                                            source = "tunnel",
                                            level = "info",
                                            message = "tick",
                                            createdAt = 3L,
                                            kind = "runtime_stopped",
                                        ),
                                    ),
                                capturedAt = 4L,
                            ),
                        )
                }
            val tunnel = Tun2SocksTunnel(bindings)

            tunnel.start(Tun2SocksConfig(socks5Port = 1080), tunFd = 7)
            val telemetry = tunnel.telemetry()

            assertEquals("running", telemetry.state)
            assertEquals(7L, telemetry.tunnelStats.txPackets)
            assertEquals(99L, telemetry.tunnelStats.rxBytes)
            assertEquals(1, telemetry.nativeEvents.size)
            tunnel.stop()
        }

    @Test
    fun tunnelWrapperReturnsIdleTelemetryWhenNativePayloadIsBlank() =
        runTest {
            val bindings =
                FakeTun2SocksBindings().apply {
                    telemetryJson = ""
                }
            val tunnel = Tun2SocksTunnel(bindings)

            tunnel.start(Tun2SocksConfig(socks5Port = 1080), tunFd = 22)
            val telemetry = tunnel.telemetry()

            assertEquals("idle", telemetry.state)
            assertTrue(telemetry.nativeEvents.isEmpty())
            tunnel.stop()
        }

    private fun armRuntime(runtime: Any): CompletableDeferred<Unit> {
        val startupSignal = CompletableDeferred<Unit>()
        runtime.javaClass.getDeclaredField("handle").apply {
            isAccessible = true
            setLong(runtime, 1L)
        }
        runtime.javaClass.getDeclaredField("readinessSignal").apply {
            isAccessible = true
            set(runtime, startupSignal)
        }
        return startupSignal
    }
}
