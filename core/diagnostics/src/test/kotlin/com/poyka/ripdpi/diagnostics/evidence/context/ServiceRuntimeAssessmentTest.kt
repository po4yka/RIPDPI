package com.poyka.ripdpi.diagnostics.evidence.context

import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.RuntimeTelemetryState
import com.poyka.ripdpi.data.status.RuntimeTelemetryStatus
import com.poyka.ripdpi.diagnostics.evidence.context.buildServiceRuntimeAssessment
import org.junit.Assert.assertEquals
import org.junit.Test

class ServiceRuntimeAssessmentTest {
    @Test
    fun `assessment qualifies unavailable proxy snapshots with telemetry state`() {
        listOf(RuntimeTelemetryState.NoData, RuntimeTelemetryState.EngineError).forEach { state ->
            val assessment =
                buildServiceRuntimeAssessment(
                    serviceStatus = AppStatus.Running,
                    telemetry =
                        ServiceTelemetrySnapshot(
                            proxyTelemetry = NativeRuntimeSnapshot.idle(source = "proxy"),
                            proxyTelemetryStatus = RuntimeTelemetryStatus(state = state),
                        ),
                )

            assertEquals(state.wireValue, assessment.proxy?.state)
        }
    }
}
