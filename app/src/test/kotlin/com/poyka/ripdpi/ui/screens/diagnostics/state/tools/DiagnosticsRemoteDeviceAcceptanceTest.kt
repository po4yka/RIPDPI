package com.poyka.ripdpi.ui.screens.diagnostics.state.tools

import com.poyka.ripdpi.activities.FakeStringResolver
import com.poyka.ripdpi.service.check.acceptance.RemoteDeviceAcceptanceDevice
import com.poyka.ripdpi.service.check.acceptance.RemoteDeviceAcceptanceGate
import com.poyka.ripdpi.service.check.acceptance.RemoteDeviceAcceptanceReport
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class DiagnosticsRemoteDeviceAcceptanceTest {
    @Test
    fun `binding starts gate and emits its redacted report`() {
        val gate = RecordingAcceptanceGate()
        val binding = DiagnosticsRemoteDeviceAcceptance(gate, FakeStringResolver())
        val scope = TestScope()
        var effect: DiagnosticsEffect? = null

        binding.start(scope)
        binding.share {
            effect = it
            true
        }

        assertSame(scope, gate.startedScope)
        assertEquals(
            "{\"format\":\"ripdpi_remote_device_acceptance_v2\"}",
            (effect as DiagnosticsEffect.ShareTextRequested).body,
        )
    }

    private class RecordingAcceptanceGate : RemoteDeviceAcceptanceGate {
        override val report =
            MutableStateFlow(
                RemoteDeviceAcceptanceReport(
                    device = RemoteDeviceAcceptanceDevice("SM-S928B", "XSG", 35, "arm64-v8a"),
                ),
            )
        var startedScope: CoroutineScope? = null

        override fun start(scope: CoroutineScope) {
            startedScope = scope
        }

        override fun renderRedactedReport(): String = "{\"format\":\"ripdpi_remote_device_acceptance_v2\"}"
    }
}
