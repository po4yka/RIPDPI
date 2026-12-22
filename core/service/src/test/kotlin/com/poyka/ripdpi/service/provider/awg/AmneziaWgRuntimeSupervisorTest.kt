package com.poyka.ripdpi.service.provider.awg

import com.poyka.ripdpi.core.ResolvedRipDpiAmneziaWgConfig
import com.poyka.ripdpi.core.RipDpiAmneziaWgFactory
import com.poyka.ripdpi.core.RipDpiAmneziaWgObfuscationConfig
import com.poyka.ripdpi.core.RipDpiAmneziaWgRuntime
import com.poyka.ripdpi.core.runtime.LocalSocksCredentialRegistry
import com.poyka.ripdpi.core.runtime.RuntimeReadinessTimeoutException
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.awg.AwgActivationObfuscation
import com.poyka.ripdpi.data.awg.AwgActivationRequest
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.RuntimeTelemetryOutcome
import com.poyka.ripdpi.data.status.ServiceStartupRejectedException
import com.poyka.ripdpi.service.platform.supervision.SupervisorExitCause
import com.poyka.ripdpi.service.platform.supervision.SupervisorStartupFailureException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class AmneziaWgRuntimeSupervisorTest {
    @Test
    fun explicitStopReportsExpectedAmneziaWgExitCause() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val factory = TestRipDpiAmneziaWgFactory()
            val resolver = RecordingAmneziaWgRuntimeConfigResolver()
            val supervisor =
                AmneziaWgRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    amneziaWgFactory = factory,
                    runtimeConfigResolver = resolver,
                    activeRegistry = ActiveAwgRuntimeRegistry(),
                )
            val exits = mutableListOf<SupervisorExitCause>()

            supervisor.start(sampleRequest()) { exits += it }
            supervisor.stop()
            advanceUntilIdle()

            assertEquals(listOf(SupervisorExitCause.ExpectedStop), exits)
        }

    @Test
    fun suspendingStopSignalsOnceAndPublishesExpectedExitBeforeNativeCompletion() =
        runTest {
            val factory = TestRipDpiAmneziaWgFactory()
            val supervisor =
                AmneziaWgRuntimeSupervisor(
                    backgroundScope,
                    StandardTestDispatcher(testScheduler),
                    factory,
                    RecordingAmneziaWgRuntimeConfigResolver(),
                    activeRegistry = ActiveAwgRuntimeRegistry(),
                )
            val exits = mutableListOf<SupervisorExitCause>()
            supervisor.start(sampleRequest()) { exits += it }
            val runtime = factory.lastRuntime
            val stopGate = CompletableDeferred<Unit>()
            runtime.stopGate = stopGate
            val stopping = backgroundScope.launch { supervisor.stop() }
            runCurrent()
            runtime.complete(0)
            runCurrent()
            assertEquals(listOf(SupervisorExitCause.ExpectedStop), exits)
            stopGate.complete(Unit)
            stopping.join()
            assertEquals(1, runtime.stopCount)
            assertEquals(null, supervisor.runtime)
        }

    @Test
    fun nonZeroExitReportsAmneziaWgCrashCause() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val factory = TestRipDpiAmneziaWgFactory()
            val supervisor =
                AmneziaWgRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    amneziaWgFactory = factory,
                    runtimeConfigResolver = RecordingAmneziaWgRuntimeConfigResolver(),
                    activeRegistry = ActiveAwgRuntimeRegistry(),
                )
            val exits = mutableListOf<SupervisorExitCause>()

            supervisor.start(sampleRequest()) { exits += it }
            factory.lastRuntime.complete(29)
            runCurrent()
            advanceUntilIdle()

            assertEquals(listOf(SupervisorExitCause.Crash(29)), exits)
        }

    @Test
    fun startResolvesTheRequestIntoTheNativeConfigItStartsWith() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val factory = TestRipDpiAmneziaWgFactory()
            val resolver = RecordingAmneziaWgRuntimeConfigResolver()
            val supervisor =
                AmneziaWgRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    amneziaWgFactory = factory,
                    runtimeConfigResolver = resolver,
                    activeRegistry = ActiveAwgRuntimeRegistry(),
                )

            supervisor.start(sampleRequest()) {}
            advanceUntilIdle()

            // The supervisor resolved the app-reachable request into the engine
            // config and handed exactly that config to the native runtime.
            assertEquals("awg-test", resolver.lastRequest?.profileId)
            val started = factory.lastRuntime.lastConfig
            assertEquals("awg-test", started?.profileId)
            assertEquals("vpn.example.org", started?.endpointHost)
            assertEquals(51820, started?.endpointPort)
            assertEquals(7, started?.amnezia?.s3)
            assertEquals(9, started?.amnezia?.s4)
            assertEquals("<b 0xdeadbeef>", started?.amnezia?.i1)

            supervisor.stop()
            advanceUntilIdle()
        }

    @Test
    fun eachSessionRequiresItsOwnListenerCredentialsAndKeepsTheMigrationMatch() =
        runTest {
            val factory = TestRipDpiAmneziaWgFactory()
            val resolver = RecordingAmneziaWgRuntimeConfigResolver()
            val registry = ActiveAwgRuntimeRegistry()
            val supervisor =
                AmneziaWgRuntimeSupervisor(
                    backgroundScope,
                    StandardTestDispatcher(testScheduler),
                    factory,
                    resolver,
                    activeRegistry = registry,
                )

            val first = supervisor.start(sampleRequest()) {}
            assertEquals(first, factory.lastRuntime.lastConfig?.localSocksAuth)
            assertEquals(first, LocalSocksCredentialRegistry.lookup("127.0.0.1", 10808))
            assertNotNull(registry.capture(resolver.resolve(sampleRequest())))
            supervisor.stop()
            assertNull(LocalSocksCredentialRegistry.lookup("127.0.0.1", 10808))

            val second = supervisor.start(sampleRequest()) {}
            assertNotEquals(first, second)
            supervisor.stop()
        }

    @Test
    fun pollTelemetryReturnsEngineErrorWhenAmneziaWgRuntimeThrows() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val factory = TestRipDpiAmneziaWgFactory()
            val supervisor =
                AmneziaWgRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    amneziaWgFactory = factory,
                    runtimeConfigResolver = RecordingAmneziaWgRuntimeConfigResolver(),
                    activeRegistry = ActiveAwgRuntimeRegistry(),
                )

            supervisor.start(sampleRequest()) {}
            factory.lastRuntime.telemetryFailure = IOException("amneziawg telemetry crash")

            val telemetry = supervisor.pollTelemetry()

            assertTrue(telemetry is RuntimeTelemetryOutcome.EngineError)
            assertEquals(
                "amneziawg telemetry crash",
                (telemetry as RuntimeTelemetryOutcome.EngineError).message,
            )
        }

    @Test
    fun pollTelemetryReturnsNoDataWhenAmneziaWgRuntimeIsMissing() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val supervisor =
                AmneziaWgRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    amneziaWgFactory = TestRipDpiAmneziaWgFactory(),
                    runtimeConfigResolver = RecordingAmneziaWgRuntimeConfigResolver(),
                    activeRegistry = ActiveAwgRuntimeRegistry(),
                )

            assertEquals(RuntimeTelemetryOutcome.NoData, supervisor.pollTelemetry())
        }

    @Test
    fun failedStartsAreRetriedWithFreshRuntimesWithinTheCohortBudget() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            var created = 0
            val factory =
                TestRipDpiAmneziaWgFactory {
                    TestAmneziaWgRuntime().apply {
                        if (++created < 4) startFailure = IOException("handshake dropped $created")
                    }
                }
            val exits = mutableListOf<SupervisorExitCause>()
            val supervisor =
                AmneziaWgRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    amneziaWgFactory = factory,
                    runtimeConfigResolver = RecordingAmneziaWgRuntimeConfigResolver(),
                    activeRegistry = ActiveAwgRuntimeRegistry(),
                    handshakeAttempts = { 4 },
                )

            supervisor.start(sampleRequest()) { exits += it }
            advanceUntilIdle()

            assertEquals(4, factory.runtimes.size)
            assertTrue(supervisor.runtime === factory.lastRuntime)
            assertEquals(emptyList<SupervisorExitCause>(), exits)
            supervisor.stop()
        }

    @Test
    fun exhaustedBudgetReportsOnlyTheLastStartupFailure() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            for (budget in listOf(1, 4)) {
                var created = 0
                val factory =
                    TestRipDpiAmneziaWgFactory {
                        TestAmneziaWgRuntime().apply { startFailure = IOException("handshake dropped ${++created}") }
                    }
                val supervisor =
                    AmneziaWgRuntimeSupervisor(
                        scope = backgroundScope,
                        dispatcher = dispatcher,
                        amneziaWgFactory = factory,
                        runtimeConfigResolver = RecordingAmneziaWgRuntimeConfigResolver(),
                        activeRegistry = ActiveAwgRuntimeRegistry(),
                        handshakeAttempts = { budget },
                    )

                val error = runCatching { supervisor.start(sampleRequest()) {} }.exceptionOrNull()

                assertEquals(budget, factory.runtimes.size)
                assertTrue(error is SupervisorStartupFailureException)
                assertEquals("handshake dropped $budget", error?.message)
                assertEquals(null, supervisor.runtime)
            }
        }

    @Test
    fun readinessTimeoutAfterEveryAttemptFailsWithTypedReasonWithoutRawState() =
        runTest {
            val factory =
                TestRipDpiAmneziaWgFactory {
                    TestAmneziaWgRuntime().apply {
                        awaitReadyFailure = RuntimeReadinessTimeoutException("AmneziaWG readiness timed out state=idle")
                    }
                }
            val supervisor =
                AmneziaWgRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    amneziaWgFactory = factory,
                    runtimeConfigResolver = RecordingAmneziaWgRuntimeConfigResolver(),
                    activeRegistry = ActiveAwgRuntimeRegistry(),
                    handshakeAttempts = { 2 },
                )

            val error = runCatching { supervisor.start(sampleRequest()) {} }.exceptionOrNull()

            assertEquals(2, factory.runtimes.size)
            assertEquals(
                FailureReason.AmneziaWgUnreachable,
                (error as ServiceStartupRejectedException).reason,
            )
            assertTrue(error.message?.contains("state=") == false)
            assertEquals(null, supervisor.runtime)
        }

    private fun sampleRequest(): AwgActivationRequest =
        AwgActivationRequest(
            profileId = "awg-test",
            privateKey = "privkey==",
            peerPublicKey = "peerpub==",
            presharedKey = "psk==",
            endpointHost = "vpn.example.org",
            endpointPort = 51820,
            interfaceAddressV4 = "10.8.0.2/32",
            obfuscation = AwgActivationObfuscation(jc = 4, s3 = 7, s4 = 9, i1 = "<b 0xdeadbeef>"),
        )
}

internal class TestAmneziaWgRuntime : RipDpiAmneziaWgRuntime {
    private var exitCode = CompletableDeferred<Int>()
    private val ready = CompletableDeferred<Unit>()

    var startFailure: Throwable? = null
    var awaitReadyFailure: Exception? = null
    var awaitReadyGate: CompletableDeferred<Unit>? = null
    var stopFailure: Throwable? = null
    var stopGate: CompletableDeferred<Unit>? = null
    var telemetryFailure: Throwable? = null
    var telemetry: NativeRuntimeSnapshot =
        NativeRuntimeSnapshot(
            source = "amneziawg",
            state = "running",
            health = "healthy",
        )
    var lastConfig: ResolvedRipDpiAmneziaWgConfig? = null
        private set
    var stopCount: Int = 0
        private set

    override suspend fun start(config: ResolvedRipDpiAmneziaWgConfig): Int {
        lastConfig = config
        startFailure?.let {
            ready.completeExceptionally(it)
            throw it
        }
        ready.complete(Unit)
        return exitCode.await()
    }

    override suspend fun awaitReady(timeoutMillis: Long) {
        awaitReadyFailure?.let { throw it }
        awaitReadyGate?.await()
        ready.await()
    }

    override suspend fun stop() {
        stopCount += 1
        stopGate?.await()
        stopFailure?.let { throw it }
        if (!exitCode.isCompleted) {
            exitCode.complete(0)
        }
    }

    override suspend fun pollTelemetry(): NativeRuntimeSnapshot {
        telemetryFailure?.let { throw it }
        return telemetry
    }

    fun complete(code: Int) {
        if (!exitCode.isCompleted) {
            exitCode.complete(code)
        }
    }
}

internal class TestRipDpiAmneziaWgFactory(
    private val runtimeFactory: () -> TestAmneziaWgRuntime = { TestAmneziaWgRuntime() },
) : RipDpiAmneziaWgFactory {
    val runtimes = mutableListOf<TestAmneziaWgRuntime>()

    val lastRuntime: TestAmneziaWgRuntime
        get() = runtimes.last()

    override fun create(): RipDpiAmneziaWgRuntime =
        runtimeFactory().also { runtime ->
            runtimes += runtime
        }
}

internal class RecordingAmneziaWgRuntimeConfigResolver : AmneziaWgRuntimeConfigResolver {
    var lastRequest: AwgActivationRequest? = null
        private set

    override fun resolve(request: AwgActivationRequest): ResolvedRipDpiAmneziaWgConfig {
        lastRequest = request
        return ResolvedRipDpiAmneziaWgConfig(
            enabled = true,
            profileId = request.profileId,
            privateKey = request.privateKey,
            peerPublicKey = request.peerPublicKey,
            presharedKey = request.presharedKey,
            endpointHost = request.endpointHost,
            endpointPort = request.endpointPort,
            interfaceAddressV4 = request.interfaceAddressV4,
            interfaceAddressV6 = request.interfaceAddressV6,
            mtu = request.mtu,
            persistentKeepalive = request.persistentKeepalive,
            amnezia =
                RipDpiAmneziaWgObfuscationConfig(
                    jc = request.obfuscation.jc,
                    jmin = request.obfuscation.jmin,
                    jmax = request.obfuscation.jmax,
                    s1 = request.obfuscation.s1,
                    s2 = request.obfuscation.s2,
                    s3 = request.obfuscation.s3,
                    s4 = request.obfuscation.s4,
                    h1 = request.obfuscation.h1,
                    h2 = request.obfuscation.h2,
                    h3 = request.obfuscation.h3,
                    h4 = request.obfuscation.h4,
                    i1 = request.obfuscation.i1,
                    i2 = request.obfuscation.i2,
                    i3 = request.obfuscation.i3,
                    i4 = request.obfuscation.i4,
                    i5 = request.obfuscation.i5,
                ),
            carrier =
                if (request.carrier ==
                    AwgActivationRequest.CARRIER_WS
                ) {
                    com.poyka.ripdpi.core.RipDpiAmneziaWgCarrierKind.Ws
                } else {
                    com.poyka.ripdpi.core.RipDpiAmneziaWgCarrierKind.Udp
                },
            carrierWsUrl = request.carrierWsUrl,
            localSocksHost = "127.0.0.1",
            localSocksPort = 10808,
        )
    }
}
