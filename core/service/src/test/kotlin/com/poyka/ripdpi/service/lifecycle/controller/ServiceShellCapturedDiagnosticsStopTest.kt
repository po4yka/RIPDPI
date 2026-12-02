package com.poyka.ripdpi.service.lifecycle.controller

import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.startAction
import com.poyka.ripdpi.data.testPauseAuthority
import com.poyka.ripdpi.service.testsupport.testShellIntentCallbacks
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ServiceShellCapturedDiagnosticsStopTest {
    @Test fun `raw stop rejected when the VPN starts blocking before its queued command runs`() =
        runTest {
            val authority = testPauseAuthority()
            val arbiter = ServiceIntentArbiter(authority)
            val start = checkNotNull(arbiter.dispatchExplicit(authority.reserveStart(Mode.VPN)))
            var allowed = true
            var stopped = false
            val shell =
                ServiceShellDelegate(
                    backgroundScope,
                    arbiter,
                    "vpn",
                    onStart = {},
                    onStop = { _, _ -> stopped = true },
                    isStopAllowed = { allowed },
                    intentCallbacks = testShellIntentCallbacks(arbiter::durableReference),
                    ioDispatcher = StandardTestDispatcher(testScheduler),
                )
            shell.onStartCommand(
                diagnosticsStopAction,
                1,
                explicitUserIntentGeneration = start.processGeneration,
                durableReference = start.durable.authority,
                activation = null,
                stopSnapshot = authority.snapshotAuthority(),
            )
            allowed = false
            runCurrent()
            assertFalse(stopped)
            allowed = true
            shell.onStartCommand(
                diagnosticsStopAction,
                2,
                explicitUserIntentGeneration = start.processGeneration,
                durableReference = start.durable.authority,
                activation = null,
                stopSnapshot = authority.snapshotAuthority(),
            )
            runCurrent()
            assertTrue(stopped)
            shell.close()
        }

    @Test fun `queued old raw diagnostic stop cannot stop a newer explicit start`() =
        runTest {
            val authority = testPauseAuthority()
            val arbiter = ServiceIntentArbiter(authority)
            val first =
                checkNotNull(arbiter.dispatchExplicit(authority.reserveStart(Mode.Proxy)))
            val firstSnapshot = authority.snapshotAuthority()
            val entered = CompletableDeferred<Unit>()
            val hold = CompletableDeferred<Unit>()
            var starts = 0
            var stops = 0
            val shell =
                ServiceShellDelegate(
                    backgroundScope,
                    arbiter,
                    "proxy",
                    onStart = {
                        starts++
                        if (starts == 1) {
                            entered.complete(Unit)
                            hold.await()
                        }
                    },
                    onStop = { _, _ -> stops++ },
                    intentCallbacks = testShellIntentCallbacks(arbiter::durableReference),
                    ioDispatcher = StandardTestDispatcher(testScheduler),
                )
            shell.onStartCommand(
                startAction,
                1,
                explicitUserIntentGeneration = first.processGeneration,
                durableReference = first.durable.authority,
                activation =
                    com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent.Activation(
                        first.durable as com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt,
                    ),
                stopSnapshot = firstSnapshot,
            )
            runCurrent()
            entered.await()
            shell.onStartCommand(
                diagnosticsStopAction,
                2,
                explicitUserIntentGeneration = first.processGeneration,
                durableReference = first.durable.authority,
                activation =
                    com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent.Activation(
                        first.durable,
                    ),
                stopSnapshot = firstSnapshot,
            )
            val newer =
                checkNotNull(arbiter.dispatchExplicit(authority.reserveStart(Mode.Proxy)))
            shell.onStartCommand(
                startAction,
                3,
                explicitUserIntentGeneration = newer.processGeneration,
                durableReference = newer.durable.authority,
                activation =
                    com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent.Activation(
                        newer.durable as com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt,
                    ),
                stopSnapshot = null,
            )
            hold.complete(Unit)
            runCurrent()
            assertEquals(0, stops)
            assertEquals(2, starts)
            assertTrue(arbiter.isCurrent(newer))
            shell.close()
        }

    @Test fun `queued old diagnostic compensation cannot stop a newer pause`() =
        runTest {
            val authority = testPauseAuthority()
            val arbiter = ServiceIntentArbiter(authority)
            val first =
                checkNotNull(arbiter.dispatchExplicit(authority.reserveStart(Mode.Proxy)))
            val firstSnapshot = authority.snapshotAuthority()
            val entered = CompletableDeferred<Unit>()
            val hold = CompletableDeferred<Unit>()
            var stops = 0
            val shell =
                ServiceShellDelegate(
                    backgroundScope,
                    arbiter,
                    "proxy",
                    onStart = {
                        entered.complete(Unit)
                        hold.await()
                    },
                    onStop = { _, _ -> stops++ },
                    isCompensatingStopCurrent = { true },
                    intentCallbacks = testShellIntentCallbacks(arbiter::durableReference),
                    ioDispatcher = StandardTestDispatcher(testScheduler),
                )
            shell.onStartCommand(
                startAction,
                1,
                explicitUserIntentGeneration = first.processGeneration,
                durableReference = first.durable.authority,
                activation =
                    com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent.Activation(
                        first.durable as com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt,
                    ),
                stopSnapshot = firstSnapshot,
            )
            runCurrent()
            entered.await()
            shell.onStartCommand(
                diagnosticsCompensatingStopAction,
                2,
                explicitUserIntentGeneration = first.processGeneration,
                durableReference = first.durable.authority,
                activation =
                    com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent.Activation(
                        first.durable,
                    ),
                stopSnapshot = firstSnapshot,
            )
            val newer = authority.begin(Mode.Proxy, 300_000, authority.snapshotAuthority())
            hold.complete(Unit)
            runCurrent()
            assertEquals(0, stops)
            assertEquals(newer, authority.snapshot())
            shell.close()
        }
}
