package com.poyka.ripdpi.ui.screens.diagnostics.tools.tlsfallback

import com.poyka.ripdpi.service.check.tlsfallback.TlsFallbackReport
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import com.poyka.ripdpi.ui.screens.diagnostics.tools.nodecheck.NodeAddressCheckTarget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException

class NodeAddressTlsFallbackTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    @Test
    fun editCancelsMeasurementAndUsesTheNewTargetOnRetry() =
        runTest {
            val firstClosed = CompletableDeferred<Unit>()
            val inputs = mutableListOf<NodeAddressCheckTarget>()
            val model =
                model { address, port, name ->
                    inputs += NodeAddressCheckTarget(address, port, name)
                    if (inputs.size == 1) {
                        try {
                            awaitCancellation()
                        } finally {
                            firstClosed.complete(Unit)
                        }
                    }
                    throw IOException("fixture")
                }

            assertTrue(inputs.isEmpty())
            model.measure()
            model.measure()
            assertEquals(TlsFallbackState.Measuring, model.state.value.fallback)
            model.onPortChanged("8443")
            firstClosed.await()
            assertEquals(TlsFallbackState.Idle, model.state.value.fallback)

            model.measure()
            assertEquals(listOf(443, 8443), inputs.map { it.port })
            assertTrue(inputs.all { it.address == "192.0.2.1" && it.serverName == "node.example.org" })
            assertEquals(TlsFallbackState.Failed, model.state.value.fallback)
        }

    @Test
    fun cancellingReturnsToIdleAndInvalidInputCannotRestartTheTrial() =
        runTest {
            val closed = CompletableDeferred<Unit>()
            var calls = 0
            val model =
                model { _, _, _ ->
                    calls++
                    try {
                        awaitCancellation()
                    } finally {
                        closed.complete(Unit)
                    }
                }

            model.measure()
            model.cancelMeasurement()
            closed.await()
            model.onServerNameChanged("")
            model.measure()

            assertEquals(1, calls)
            assertEquals(TlsFallbackState.Idle, model.state.value.fallback)
        }

    @Test
    fun repeatedCancelAndStartWaitsForClosedSockets() =
        runTest {
            val finishCleanup = CompletableDeferred<Unit>()
            val restarted = CompletableDeferred<Unit>()
            val ports = mutableListOf<Int>()
            val model =
                model { _, port, _ ->
                    ports += port
                    if (ports.size == 1) {
                        try {
                            awaitCancellation()
                        } finally {
                            withContext(NonCancellable) { finishCleanup.await() }
                        }
                    }
                    restarted.complete(Unit)
                    throw IOException("fixture")
                }

            model.measure()
            model.onPortChanged("8443")
            model.measure()
            model.onPortChanged("9443")
            model.measure()
            assertEquals(listOf(443), ports)
            finishCleanup.complete(Unit)
            restarted.await()
            assertEquals(listOf(443, 9443), ports)
        }

    private fun model(measure: suspend (String, Int, String) -> TlsFallbackReport) =
        TlsFallbackForm(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main), measure).apply {
            onAddressChanged("192.0.2.1")
            onServerNameChanged(" NODE.Example.org. ")
        }
}
