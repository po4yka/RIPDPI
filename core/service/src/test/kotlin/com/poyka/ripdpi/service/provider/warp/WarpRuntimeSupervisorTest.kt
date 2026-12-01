package com.poyka.ripdpi.service.provider.warp

import com.poyka.ripdpi.core.RelaySocketProtection
import com.poyka.ripdpi.core.RipDpiWarpConfig
import com.poyka.ripdpi.data.status.RuntimeTelemetryOutcome
import com.poyka.ripdpi.data.warp.WarpRouteModeRules
import com.poyka.ripdpi.service.platform.supervision.SupervisorExitCause
import com.poyka.ripdpi.service.relay.config.RelayRuntimeNetworkMode
import com.poyka.ripdpi.service.testsupport.ScriptedSupervisorExit
import com.poyka.ripdpi.service.testsupport.ScriptedSupervisorExitSequence
import com.poyka.ripdpi.service.testsupport.TestRipDpiWarpFactory
import com.poyka.ripdpi.service.testsupport.TestWarpRuntimeConfigResolver
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class WarpRuntimeSupervisorTest {
    @Test
    fun `actual service mode determines runtime protection policy`() =
        runTest {
            listOf(
                RelayRuntimeNetworkMode.Proxy to RelaySocketProtection.Inactive,
                RelayRuntimeNetworkMode.Vpn to RelaySocketProtection.VpnRequired,
            ).forEach { (mode, expected) ->
                val factory = TestRipDpiWarpFactory()
                val supervisor =
                    WarpRuntimeSupervisor(
                        backgroundScope,
                        StandardTestDispatcher(testScheduler),
                        factory,
                        TestWarpRuntimeConfigResolver(),
                        networkMode = mode,
                    )
                supervisor.start(
                    sampleWarpConfig(),
                    com.poyka.ripdpi.service.provider.warp
                        .RequestedWarpRuntimeReference("warp-test", 0L),
                ) {}
                assertEquals(expected, factory.lastRuntime.lastConfig?.socketProtection)
                supervisor.stop()
            }
        }

    @Test
    fun explicitStopReportsExpectedWarpExitCause() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val warpFactory = TestRipDpiWarpFactory()
            val supervisor =
                WarpRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    warpFactory = warpFactory,
                    runtimeConfigResolver = TestWarpRuntimeConfigResolver(),
                )
            val exits = mutableListOf<SupervisorExitCause>()

            supervisor.start(
                sampleWarpConfig(),
                com.poyka.ripdpi.service.provider.warp
                    .RequestedWarpRuntimeReference("warp-test", 0L),
            ) {
                exits +=
                    it
            }
            supervisor.stop()
            advanceUntilIdle()

            assertEquals(listOf(SupervisorExitCause.ExpectedStop), exits)
        }

    @Test
    fun nonZeroExitReportsWarpCrashCause() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val warpFactory = TestRipDpiWarpFactory()
            val supervisor =
                WarpRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    warpFactory = warpFactory,
                    runtimeConfigResolver = TestWarpRuntimeConfigResolver(),
                )
            val exits = mutableListOf<SupervisorExitCause>()

            supervisor.start(
                sampleWarpConfig(),
                com.poyka.ripdpi.service.provider.warp
                    .RequestedWarpRuntimeReference("warp-test", 0L),
            ) {
                exits +=
                    it
            }
            warpFactory.lastRuntime.complete(29)
            runCurrent()
            advanceUntilIdle()

            assertEquals(listOf(SupervisorExitCause.Crash(29)), exits)
        }

    @Test
    fun repeatedStartStopRecoversAfterScriptedWarpCrash() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val warpFactory = TestRipDpiWarpFactory()
            val supervisor =
                WarpRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    warpFactory = warpFactory,
                    runtimeConfigResolver = TestWarpRuntimeConfigResolver(),
                )
            val exits = mutableListOf<SupervisorExitCause>()
            val scriptedExits = ScriptedSupervisorExitSequence(ScriptedSupervisorExit.Crash(29))

            supervisor.start(
                sampleWarpConfig(),
                com.poyka.ripdpi.service.provider.warp
                    .RequestedWarpRuntimeReference("warp-test", 0L),
            ) { cause ->
                exits += cause
                supervisor.detach()
            }
            scriptedExits.applyTo(warpFactory.lastRuntime)
            runCurrent()
            advanceUntilIdle()

            supervisor.start(
                sampleWarpConfig(),
                com.poyka.ripdpi.service.provider.warp
                    .RequestedWarpRuntimeReference("warp-test", 0L),
            ) {
                exits +=
                    it
            }
            supervisor.stop()
            advanceUntilIdle()

            assertEquals(2, warpFactory.runtimes.size)
            assertEquals(0, warpFactory.runtimes[0].stopCount)
            assertEquals(1, warpFactory.runtimes[1].stopCount)
            assertEquals(
                listOf(
                    SupervisorExitCause.Crash(29),
                    SupervisorExitCause.ExpectedStop,
                ),
                exits,
            )
        }

    @Test
    fun pollTelemetryReturnsEngineErrorWhenWarpRuntimeThrows() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val warpFactory = TestRipDpiWarpFactory()
            val supervisor =
                WarpRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    warpFactory = warpFactory,
                    runtimeConfigResolver = TestWarpRuntimeConfigResolver(),
                )

            supervisor.start(
                sampleWarpConfig(),
                com.poyka.ripdpi.service.provider.warp
                    .RequestedWarpRuntimeReference("warp-test", 0L),
            ) {}
            warpFactory.lastRuntime.telemetryFailure = IOException("warp telemetry crash")

            val telemetry = supervisor.pollTelemetry()

            assertTrue(telemetry is RuntimeTelemetryOutcome.EngineError)
            assertEquals("warp telemetry crash", (telemetry as RuntimeTelemetryOutcome.EngineError).message)
        }

    @Test
    fun pollTelemetryReturnsNoDataWhenWarpRuntimeIsMissing() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val supervisor =
                WarpRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    warpFactory = TestRipDpiWarpFactory(),
                    runtimeConfigResolver = TestWarpRuntimeConfigResolver(),
                )

            assertEquals(RuntimeTelemetryOutcome.NoData, supervisor.pollTelemetry())
        }

    private fun sampleWarpConfig(): RipDpiWarpConfig =
        RipDpiWarpConfig(
            enabled = true,
            routeMode = WarpRouteModeRules,
            routeHosts = "example.com",
        )
}
