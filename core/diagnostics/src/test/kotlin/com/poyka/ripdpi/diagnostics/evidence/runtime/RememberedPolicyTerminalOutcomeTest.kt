package com.poyka.ripdpi.diagnostics.evidence.runtime

import com.poyka.ripdpi.data.DefaultServiceStateStore
import com.poyka.ripdpi.data.diagnostics.schema.policy.RememberedNetworkPolicyEntity
import com.poyka.ripdpi.data.diagnostics.store.TerminalPolicyDependencyDurableStatePrefix
import com.poyka.ripdpi.data.network.RememberedNetworkPolicySource
import com.poyka.ripdpi.data.network.RememberedNetworkPolicyStatusSuppressed
import com.poyka.ripdpi.data.network.RememberedNetworkPolicyStatusValidated
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsHistoryStores
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

internal class RememberedPolicyTerminalOutcomeTest : RuntimeTerminalPersistenceTestSupport() {
    private val storedRow =
        RememberedNetworkPolicyEntity(
            id = 5L,
            fingerprintHash = "fingerprint",
            mode = "vpn",
            summaryJson = "{}",
            proxyConfigJson = "{}",
            strategySignatureJson = "strategy-old",
            source = RememberedNetworkPolicySource.MANUAL_SESSION.encodeStorageValue(),
            status = RememberedNetworkPolicyStatusValidated,
            successCount = 3,
            failureCount = 1,
            consecutiveFailureCount = 1,
            firstObservedAt = 10L,
            lastValidatedAt = 10L,
            updatedAt = 20L,
        )

    @Test
    fun `replacement at the policy checkpoint does not retain a stale handover or seal evidence`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val state = DefaultServiceStateStore()
            val scope = monitorScope()
            val active = MutableActiveConnectionPolicyStore().apply { set(activeRememberedPolicy(stores)) }
            val coordinator = createSessionCoordinator(stores, state, scope, active)
            coordinator.registerNetworkTransitionFlush { true }
            state.setStatus(AppStatus.Running, Mode.VPN)
            coordinator.handleStatusChange(AppStatus.Running, Mode.VPN)
            coordinator.handleFailure(Sender.Proxy, FailureReason.NativeError("session failed"))
            state.updateTelemetry(finalDataPlaneTelemetry())
            val replacement = storedRow.copy(fingerprintHash = "terminal-policy")
            stores.beforeCheckpointTerminalPolicy = { stores.rememberedPoliciesState.value = listOf(replacement) }

            state.setStatus(AppStatus.Halted, Mode.VPN)
            coordinator.handleStatusChange(AppStatus.Halted, Mode.VPN)

            assertEquals(replacement, stores.rememberedPoliciesState.value.single())
            val dependencies = stores.terminalOutboxState.value
            assertFalse(dependencies.any { it.key.startsWith(TerminalPolicyDependencyDurableStatePrefix) })
            assertFalse(decodeAssessment(stores).terminalEvidenceSealed)
            scope.cancel()
        }

    @Test
    fun `a result cannot be applied to another revision of the same policy`() {
        val replacement = storedRow.copy(id = 6L)
        for (success in listOf(false, true)) {
            val outcome =
                RememberedPolicyTerminalOutcome(
                    policyId = storedRow.id,
                    mode = storedRow.mode,
                    updateStrategySignature = success,
                    updatedAt = 100L,
                )
            assertNull(outcome.applyTo(replacement, strategySignatureJson = "old-session"))
        }
    }

    @Test
    fun `a failure outcome adds to the failures stored since its snapshot`() {
        val outcome =
            RuntimeHistoryJson.decodeFromString(
                RememberedPolicyTerminalOutcome.serializer(),
                """{"policyId":5,"mode":"vpn","status":"validated","successCount":3,"failureCount":1,""" +
                    """"consecutiveFailureCount":1,"suppressedUntil":null,"lastValidatedAt":10,""" +
                    """"updateStrategySignature":false,"updatedAt":100}""",
            )

        val result = outcome.applyTo(storedRow, strategySignatureJson = "strategy-new")

        assertEquals(RememberedNetworkPolicyStatusSuppressed, result?.status)
        assertEquals(2, result?.failureCount)
        assertEquals(2, result?.consecutiveFailureCount)
        assertEquals("strategy-old", result?.strategySignatureJson)
    }

    @Test
    fun `a proved outcome keeps the failures stored since its snapshot`() {
        val outcome =
            RememberedPolicyTerminalOutcome(
                policyId = 5L,
                mode = "vpn",
                updateStrategySignature = true,
                updatedAt = 100L,
            )

        val result = outcome.applyTo(storedRow, strategySignatureJson = "strategy-new")

        assertEquals(4, result?.successCount)
        assertEquals(1, result?.failureCount)
        assertEquals(0, result?.consecutiveFailureCount)
        assertEquals("strategy-new", result?.strategySignatureJson)
        assertEquals(10L, result?.lastValidatedAt)
        assertEquals(RememberedNetworkPolicyStatusValidated, result?.status)
    }
}
