package com.poyka.ripdpi.service.runtime.policy

import com.poyka.ripdpi.data.NetworkHandoverStates
import com.poyka.ripdpi.service.platform.network.NetworkHandoverEvent
import com.poyka.ripdpi.service.runtime.session.ProxyRuntimeSession
import com.poyka.ripdpi.service.testsupport.TestNetworkHandoverMonitor
import com.poyka.ripdpi.service.testsupport.TestServiceClock
import com.poyka.ripdpi.service.testsupport.sampleFingerprint
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NetworkHandoverProcessorTest {
    @Test
    fun `late retry cannot cancel a newer handover that already started`() =
        runTest {
            val monitor = TestNetworkHandoverMonitor()
            val session = ProxyRuntimeSession()
            val initial = sampleFingerprint()
            val first = initial.copy(physicalNetworkSignature = "first")
            val latest = initial.copy(physicalNetworkSignature = "latest")
            val gate = CompletableDeferred<Unit>()
            val processor =
                NetworkHandoverProcessor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    networkHandoverMonitor = monitor,
                    retryPolicy = ExponentialHandoverRetryPolicy(1, 100L, 100L),
                    clock = TestServiceClock(),
                    serviceLabel = { "proxy" },
                    currentSession = { session },
                    canRestart = { _, _ -> true },
                    isStopping = {
                        launch { monitor.emit(NetworkHandoverEvent(first, latest, "link_refresh", 2L)) }
                        runCurrent()
                        false
                    },
                    recordPendingClassification = {},
                    updateHandoverState = { session.networkHandoverState = it },
                    performRestart = { _, event, _, _ ->
                        if (event.currentFingerprint == first) error("First handover failed")
                        gate.await()
                        latest.scopeKey()
                    },
                    onExhaustedFailure = { error("Unexpected exhaustion") },
                    handoverCooldownMillis = 10_000L,
                )
            processor.prepareMonitoring()
            processor.startMonitoring()
            monitor.emit(NetworkHandoverEvent(initial, first, "link_refresh", 1L))
            runCurrent()
            assertEquals(NetworkHandoverStates.RetryScheduled, session.networkHandoverState)
            advanceTimeBy(100L)
            runCurrent()
            gate.complete(Unit)
            runCurrent()

            assertEquals(NetworkHandoverStates.RuntimeReady, session.networkHandoverState)
            assertEquals("latest", session.lastSuccessfulHandoverPhysicalSignature)
        }
}
