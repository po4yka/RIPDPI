package com.poyka.ripdpi.services

import android.content.Intent
import com.poyka.ripdpi.data.ProfileMutationRecoveryAccess
import com.poyka.ripdpi.data.runtime.state.PausePhase
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.testPauseAuthority
import com.poyka.ripdpi.data.testProfileRecovery
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopOutcome
import com.poyka.ripdpi.service.lifecycle.controller.ServiceIntentArbiter
import com.poyka.ripdpi.service.testsupport.TestServiceStateStore
import com.poyka.ripdpi.service.vpn.killswitch.LiveVpnLockdownReader
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TimedPauseReservationRaceTest {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `boot deadline releases broadcast once without losing a stored pause during recovery`() =
        runTest {
            val authority = testPauseAuthority()
            val intent = authority.begin(Mode.Proxy, 300_000, authority.snapshotAuthority())
            assertTrue(authority.transition(intent, PausePhase.Paused, null))
            val stored = authority.snapshot()
            val recovery =
                object : ProfileMutationRecoveryAccess by testProfileRecovery() {
                    override suspend fun recover(): Unit = kotlinx.coroutines.awaitCancellation()
                }
            val controller =
                TimedPauseController(
                    AndroidPausePlatform(RuntimeEnvironment.getApplication()),
                    authority,
                    recovery,
                    TestServiceStateStore(),
                    LiveVpnLockdownReader(),
                    ServiceIntentArbiter(authority),
                )
            var finished = 0
            val failures = mutableListOf<Throwable>()
            launchBoundedBootResume(
                scope = this,
                resume = { controller.restoreAfterBoot(Intent.ACTION_BOOT_COMPLETED) },
                onFailure = failures::add,
                finish = { finished++ },
            ).join()

            assertEquals(8_000L, testScheduler.currentTime)
            assertEquals(1, finished)
            assertTrue(failures.single() is kotlinx.coroutines.TimeoutCancellationException)
            assertEquals(stored, authority.snapshot())
        }

    @Test
    fun `pause queued behind checked Start cannot adopt its newer authority`() =
        runTest {
            val authority = testPauseAuthority()
            val arbiter = ServiceIntentArbiter(authority)
            val mutex = Mutex()
            val startEntered = CompletableDeferred<Unit>()
            val commitStart = CompletableDeferred<Unit>()
            val pauseQueued = CompletableDeferred<Unit>()
            val calls = AtomicInteger()
            val recovery =
                object : ProfileMutationRecoveryAccess by testProfileRecovery() {
                    override suspend fun <T> readRecovered(block: suspend () -> T): T {
                        if (calls.incrementAndGet() == 2) pauseQueued.complete(Unit)
                        return mutex.withLock { block() }
                    }
                }
            val state = TestServiceStateStore(initialStatus = AppStatus.Running to Mode.Proxy)
            var teardowns = 0
            val controller =
                TimedPauseController(
                    AndroidPausePlatform(RuntimeEnvironment.getApplication()),
                    authority,
                    recovery,
                    state,
                    LiveVpnLockdownReader(),
                    arbiter,
                )
            controller.attach(
                PausedServiceHost(
                    Any(),
                    Mode.Proxy,
                    backgroundScope,
                    release = {
                        teardowns++
                        RuntimeStopOutcome.FullyReleased
                    },
                    resume = {},
                    showPaused = {},
                    stopShell = { RuntimeStopOutcome.FullyReleased },
                    discardIdleShell = {},
                ),
            )
            val start =
                async {
                    recovery
                        .readRecovered {
                            startEntered.complete(Unit)
                            commitStart.await()
                            authority.reserveStart(Mode.Proxy)
                        }.let { checkNotNull(arbiter.dispatchExplicit(it)) }
                }
            startEntered.await()
            val olderPause = async { runCatching { controller.pause(300_000L) } }
            pauseQueued.await()
            commitStart.complete(Unit)
            val newer = start.await()
            olderPause.await()

            assertTrue(arbiter.isCurrent(newer))
            assertEquals(newer.durable.authority, authority.reference())
            assertNull(authority.snapshot())
            assertEquals(0, teardowns)
            assertEquals(AppStatus.Running to Mode.Proxy, state.status.value)
        }

    @Test
    fun `older pause return cannot advance process intent after newer Start dispatch`() =
        runTest {
            val authority = testPauseAuthority()
            val arbiter = ServiceIntentArbiter(authority)
            val mutex = Mutex()
            val reserved = CompletableDeferred<Unit>()
            val returnPause = CompletableDeferred<Unit>()
            val calls = AtomicInteger()
            val recovery =
                object : ProfileMutationRecoveryAccess by testProfileRecovery() {
                    override suspend fun <T> readRecovered(block: suspend () -> T): T {
                        val result = mutex.withLock { block() }
                        if (calls.getAndIncrement() == 0) {
                            reserved.complete(Unit)
                            returnPause.await()
                        }
                        return result
                    }
                }
            val state = TestServiceStateStore(initialStatus = AppStatus.Running to Mode.Proxy)
            var teardowns = 0
            val controller =
                TimedPauseController(
                    AndroidPausePlatform(RuntimeEnvironment.getApplication()),
                    authority,
                    recovery,
                    state,
                    LiveVpnLockdownReader(),
                    arbiter,
                )
            controller.attach(
                PausedServiceHost(
                    Any(),
                    Mode.Proxy,
                    backgroundScope,
                    release = { intent ->
                        if (authority.isCurrent(intent)) {
                            teardowns++
                            RuntimeStopOutcome.FullyReleased
                        } else {
                            RuntimeStopOutcome.Superseded
                        }
                    },
                    resume = {},
                    showPaused = {},
                    stopShell = { RuntimeStopOutcome.FullyReleased },
                    discardIdleShell = {},
                ),
            )
            val olderPause = async { controller.pause(300_000L) }
            reserved.await()
            val receipt = recovery.readRecovered { authority.reserveStart(Mode.Proxy) }
            val newer = checkNotNull(arbiter.dispatchExplicit(receipt))
            returnPause.complete(Unit)
            olderPause.await()

            assertTrue(arbiter.isCurrent(newer))
            assertEquals(newer.durable.authority, authority.reference())
            assertNull(authority.snapshot())
            assertEquals(0, teardowns)
            assertEquals(AppStatus.Running to Mode.Proxy, state.status.value)
        }
}
