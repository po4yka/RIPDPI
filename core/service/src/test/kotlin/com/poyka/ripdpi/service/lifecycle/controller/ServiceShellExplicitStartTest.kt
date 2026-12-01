package com.poyka.ripdpi.service.lifecycle.controller

import com.poyka.ripdpi.data.status.startAction
import com.poyka.ripdpi.data.status.stopAction
import com.poyka.ripdpi.service.lifecycle.command.RuntimeResumeIntentTracker
import com.poyka.ripdpi.service.relay.model.TransportFailoverTarget
import com.poyka.ripdpi.service.relay.model.TransportKindAmneziaWg
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ServiceShellExplicitStartTest {
    @Test
    fun `explicit profile command bypasses simple reset and preserves target`() =
        runTest {
            val fixture = Fixture(this)
            fixture.publishAwg()
            runCurrent()
            assertEquals("awg-newer", fixture.selectedProfile)
            assertEquals(listOf("standalone-start"), fixture.operations)
            assertEquals(1, fixture.acceptedStarts)
        }

    @Test
    fun `queued ordinary start cannot clear a newer standalone selection`() =
        runTest {
            val releaseQueue = CompletableDeferred<Unit>()
            val fixture = Fixture(this, diagnostics = { releaseQueue.await() })
            fixture.deliverDiagnostics()
            runCurrent()
            fixture.deliverStart(fixture.acceptStart())
            fixture.publishAwg()
            releaseQueue.complete(Unit)
            runCurrent()
            assertEquals("awg-newer", fixture.selectedProfile)
            assertEquals(listOf("standalone-start"), fixture.operations)
        }

    @Test
    fun `suspended ordinary preparation cannot clear or start over newer profile`() =
        runTest {
            val releasePrepare = CompletableDeferred<Unit>()
            val fixture = Fixture(this, prepare = { releasePrepare.await() })
            fixture.deliverStart(fixture.acceptStart())
            runCurrent()
            fixture.publishAwg()
            releasePrepare.complete(Unit)
            runCurrent()
            assertEquals("awg-newer", fixture.selectedProfile)
            assertEquals(listOf("standalone-start"), fixture.operations)
        }

    @Test
    fun `delayed old command is rejected before recording accepted start`() =
        runTest {
            val fixture = Fixture(this)
            val oldGeneration = fixture.acceptStart()
            fixture.publishAwg()
            fixture.deliverStart(oldGeneration)
            runCurrent()
            assertEquals("awg-newer", fixture.selectedProfile)
            assertEquals(1, fixture.acceptedStarts)
            assertEquals(listOf("standalone-start"), fixture.operations)
        }

    @Test
    fun `newer ordinary user start retakes standalone authority`() =
        runTest {
            val fixture = Fixture(this)
            fixture.publishAwg()
            runCurrent()
            fixture.deliverStart(fixture.acceptStart())
            runCurrent()
            assertNull(fixture.selectedProfile)
            assertEquals(listOf("standalone-start", "ordinary-start"), fixture.operations)
        }

    @Test
    fun `unstamped explicit command cannot mutate selection`() =
        runTest {
            val fixture = Fixture(this)
            fixture.selectedProfile = "awg-existing"
            fixture.delegate.onStartCommand(
                startAction,
                1,
                durableReference =
                    com.poyka.ripdpi.data.runtime.state
                        .PauseAuthorityRef(0),
                activation = null,
                stopSnapshot = fixture.stopSnapshot,
            )
            runCurrent()
            assertEquals("awg-existing", fixture.selectedProfile)
            assertEquals(0, fixture.acceptedStarts)
            assertEquals(emptyList<String>(), fixture.operations)
        }

    @Test
    fun `delayed dispatched stop cannot invalidate a newer start`() =
        runTest {
            val fixture = Fixture(this)
            fixture.acceptStop()
            val stopGeneration = fixture.arbiter.captureExplicitUserIntentGeneration()
            val startGeneration = fixture.acceptStart()
            fixture.delegate.onStartCommand(
                stopAction,
                1,
                explicitUserIntentGeneration = stopGeneration,
                durableReference = fixture.stopReference(),
                activation = null,
                stopSnapshot = fixture.stopSnapshot,
            )
            fixture.deliverStart(startGeneration)
            runCurrent()
            assertEquals(startGeneration, fixture.arbiter.captureExplicitUserIntentGeneration())
            assertEquals(listOf("ordinary-start"), fixture.operations)
        }

    @Test
    fun `queued notification stop cannot stop a newer accepted start`() =
        runTest {
            val fixture = Fixture(this)
            fixture.delegate.onStartCommand(
                notificationStopAction,
                1,
                durableReference =
                    com.poyka.ripdpi.data.runtime.state
                        .PauseAuthorityRef(0),
                activation = null,
                stopSnapshot = fixture.stopSnapshot,
            )
            fixture.deliverStart(fixture.acceptStart())
            runCurrent()
            assertEquals(listOf("ordinary-start"), fixture.operations)
        }

    @Test
    fun `accepted dispatched stop records without advancing generation twice`() =
        runTest {
            val fixture = Fixture(this)
            fixture.acceptStop()
            val generation = fixture.arbiter.captureExplicitUserIntentGeneration()
            fixture.delegate.onStartCommand(
                stopAction,
                1,
                explicitUserIntentGeneration = generation,
                durableReference = fixture.stopReference(),
                activation = null,
                stopSnapshot = fixture.stopSnapshot,
            )
            runCurrent()
            fixture.checkedStopRecorded.await()
            runCurrent()
            assertEquals(generation, fixture.arbiter.captureExplicitUserIntentGeneration())
            assertEquals(listOf("stop"), fixture.operations)
        }

    private class Fixture(
        scope: TestScope,
        diagnostics: suspend () -> Unit = {},
        prepare: suspend () -> Unit = {},
    ) {
        val authority =
            com.poyka.ripdpi.data
                .testPauseAuthority()
        val arbiter = ServiceIntentArbiter(authority)
        val checkedStopRecorded = kotlinx.coroutines.CompletableDeferred<Unit>()
        val operations = mutableListOf<String>()
        var selectedProfile: String? = null
        var acceptedStarts = 0
        private val recorder =
            AcceptedUserStopRecorder(
                profileRecovery =
                    com.poyka.ripdpi.data
                        .testProfileRecovery(),
                pauseAuthority = authority,
                bootSessionStateStore = InMemoryBootSessionStateStore(),
                runtimeResumeIntentTracker = RuntimeResumeIntentTracker(authority),
                serviceIntentArbiter = arbiter,
            )
        val delegate =
            ServiceShellDelegate(
                serviceScope = scope.backgroundScope,
                serviceIntentArbiter = arbiter,
                serviceLabel = "vpn",
                onStart = { operations += "ordinary-start" },
                onStartWithId = { action, _ ->
                    if (action == diagnosticsStartAction) diagnostics() else operations += "ordinary-start"
                },
                onStop = { _, _ -> operations += "stop" },
                beforeUserStart = { guard ->
                    prepare()
                    guard.runIfCurrent { selectedProfile = null }
                },
                intentCallbacks =
                    ServiceShellIntentCallbacks(
                        acceptedStart = { acceptedStarts++ },
                        acceptedStop = { command ->
                            recorder.record(command).also { checkedStopRecorded.complete(Unit) }
                        },
                    ),
                transportFailoverCommandHandler =
                    TransportFailoverCommandHandler(
                        restart = { _, _ -> error("Unexpected automatic failover") },
                        activate = { id, target ->
                            assertEquals(42L, id)
                            assertEquals(TransportFailoverTarget(TransportKindAmneziaWg, "awg-newer"), target)
                            operations += "standalone-start"
                        },
                    ),
                ioDispatcher = StandardTestDispatcher(scope.testScheduler),
            )

        private val starts = mutableMapOf<Long, com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt>()
        private var stopped: com.poyka.ripdpi.data.runtime.state.RuntimeStopReceipt? = null
        var stopSnapshot = authority.snapshotAuthority()
            private set

        fun acceptStart(): Long {
            val receipt = authority.reserveStart(com.poyka.ripdpi.data.status.Mode.VPN)
            val lease = checkNotNull(arbiter.dispatchExplicit(receipt))
            starts[lease.processGeneration] = receipt
            return lease.processGeneration
        }

        fun acceptStop(): Long {
            val receipt = authority.reserveStop()
            val lease = checkNotNull(arbiter.dispatchExplicit(receipt))
            stopped = receipt
            stopSnapshot = authority.snapshotAuthority()
            return lease.processGeneration
        }

        fun stopReference() = checkNotNull(stopped).authority

        fun deliverDiagnostics() {
            val generation = acceptStart()
            val receipt = checkNotNull(starts[generation])
            delegate.onStartCommand(
                diagnosticsStartAction,
                1,
                explicitUserIntentGeneration = generation,
                durableReference = receipt.authority,
                activation =
                    com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
                        .Activation(receipt),
                stopSnapshot = null,
            )
        }

        fun deliverStart(generation: Long) {
            val receipt = checkNotNull(starts[generation])
            delegate.onStartCommand(
                startAction,
                2,
                explicitUserIntentGeneration = generation,
                durableReference = receipt.authority,
                activation =
                    com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
                        .Activation(receipt),
                stopSnapshot = null,
            )
        }

        fun publishAwg() {
            arbiter.serialize {
                val generation = acceptStart()
                val receipt = checkNotNull(starts[generation])
                selectedProfile = "awg-newer"
                delegate.onStartCommand(
                    transportActivationStartAction,
                    3,
                    42L,
                    TransportFailoverTarget(TransportKindAmneziaWg, "awg-newer"),
                    explicitUserIntentGeneration = generation,
                    durableReference = receipt.authority,
                    activation =
                        com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
                            .Activation(receipt),
                    stopSnapshot = null,
                )
            }
        }
    }
}
