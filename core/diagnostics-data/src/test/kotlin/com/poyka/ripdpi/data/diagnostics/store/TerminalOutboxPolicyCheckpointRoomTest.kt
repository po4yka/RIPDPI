package com.poyka.ripdpi.data.diagnostics.store

import com.poyka.ripdpi.data.diagnostics.schema.DiagnosticsDurableStateEntity
import com.poyka.ripdpi.data.diagnostics.schema.policy.BypassUsageSessionEntity
import com.poyka.ripdpi.data.diagnostics.schema.policy.RememberedNetworkPolicyEntity
import com.poyka.ripdpi.data.network.NetworkFingerprintSummary
import com.poyka.ripdpi.data.network.RememberedNetworkPolicyJson
import com.poyka.ripdpi.data.network.RememberedNetworkPolicySource
import com.poyka.ripdpi.data.network.RememberedNetworkPolicyStatusObserved
import com.poyka.ripdpi.data.network.RememberedNetworkPolicyStatusValidated
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TerminalOutboxPolicyCheckpointRoomTest : DiagnosticsRoomStoreTestBase() {
    @Test
    fun `replacement ignores late session writes and replay even when both versions have the same timestamp`() =
        runTest {
            val records = RoomRememberedNetworkPolicyRecordStore(dao, clock)
            val policies = DefaultRememberedNetworkPolicyStore(records, clock)
            val outbox = RoomDiagnosticsTerminalOutboxStore(db, dao)
            val source = RememberedNetworkPolicySource.MANUAL_SESSION
            val first =
                RememberedNetworkPolicyJson(
                    fingerprintHash = "same-network",
                    mode = "vpn",
                    summary =
                        NetworkFingerprintSummary(
                            transport = "wifi",
                            networkState = "validated",
                            identityKind = "wifi",
                            privateDnsMode = "system",
                            dnsServerCount = 1,
                        ),
                    proxyConfigJson = "{}",
                )
            val original = policies.rememberValidatedPolicy(first, source, validatedAt = 10L)
            val applied = policies.recordApplied(original, appliedAt = 10L)
            val marker = outboxMarker("old-session")
            outbox.beginTerminalOutbox(finishedSession("old-session"), marker, policyDependency = null)
            val changed = first.copy(proxyConfigJson = """{"socks5Port":1080}""")
            val replacement = policies.rememberValidatedPolicy(changed, source, validatedAt = 10L)

            policies.recordApplied(applied, appliedAt = 20L)
            policies.recordFailure(applied, failedAt = 30L)
            assertTrue(
                outbox.checkpointTerminalPolicy(
                    policyId = applied.id,
                    update = { current -> current.copy(strategySignatureJson = "old-signature") },
                    expectedMarker = marker,
                    replacementMarker = marker.copy(value = "session-upsert"),
                ),
            )

            assertEquals(replacement, dao.getRememberedNetworkPolicy(first.fingerprintHash, first.mode))
            assertNull(replacement.lastAppliedAt)
            assertNull(dao.getRememberedNetworkPolicyById(applied.id))
            val revalidated = policies.rememberValidatedPolicy(changed, source, validatedAt = 40L)
            assertEquals(replacement.id, revalidated.id)
            assertEquals(2, revalidated.successCount)
        }

    @Test
    fun `terminal outbox does not restore a remembered policy deleted before the checkpoint`() =
        runTest {
            val store = RoomDiagnosticsTerminalOutboxStore(db, dao)
            val marker = outboxMarker("usage-deleted-policy")
            store.beginTerminalOutbox(finishedSession("usage-deleted-policy"), marker, policyDependency = null)
            val deletedPolicy =
                policy(fingerprintHash = "deleted-policy", status = RememberedNetworkPolicyStatusValidated)

            assertTrue(
                store.checkpointTerminalPolicy(
                    policyId = deletedPolicy.id,
                    update = { deletedPolicy },
                    expectedMarker = marker,
                    replacementMarker = marker.copy(value = "session-upsert"),
                ),
            )

            assertNull(dao.getRememberedNetworkPolicy("deleted-policy", "vpn"))
        }

    @Test
    fun `concurrent store and terminal outbox updates keep every failure`() =
        runTest {
            val outbox = RoomDiagnosticsTerminalOutboxStore(db, dao)
            val recordStore = RoomRememberedNetworkPolicyRecordStore(dao, clock)
            val policyStore = DefaultRememberedNetworkPolicyStore(recordStore, clock)
            val snapshot = policy(fingerprintHash = "shared-policy", status = RememberedNetworkPolicyStatusObserved)
            dao.upsertRememberedNetworkPolicy(snapshot)
            val markers =
                (0 until RacingWriters).map { index ->
                    val sessionId = "usage-race-$index"
                    outboxMarker(sessionId).also { marker ->
                        outbox.beginTerminalOutbox(finishedSession(sessionId), marker, policyDependency = null)
                    }
                }

            withContext(Dispatchers.Default) {
                markers.forEach { marker ->
                    launch { policyStore.recordFailure(policy = snapshot, failedAt = 40L, allowSuppression = false) }
                    launch {
                        outbox.checkpointTerminalPolicy(
                            policyId = snapshot.id,
                            update = { current -> current.copy(failureCount = current.failureCount + 1) },
                            expectedMarker = marker,
                            replacementMarker = marker.copy(value = "session-upsert"),
                        )
                    }
                }
            }

            assertEquals(2 * RacingWriters, dao.getRememberedNetworkPolicyById(snapshot.id)?.failureCount)
        }

    @Test
    fun `a history reset during a policy update is not undone by the update`() =
        runTest {
            val resetStore = RoomDiagnosticsHistoryResetStore(db, dao)
            val roomRecords = RoomRememberedNetworkPolicyRecordStore(dao, clock)
            val resets = mutableListOf<Job>()
            val racingRecords =
                object : RememberedNetworkPolicyRecordStore by roomRecords {
                    override suspend fun getRememberedNetworkPolicyById(id: Long): RememberedNetworkPolicyEntity? {
                        val row = roomRecords.getRememberedNetworkPolicyById(id)
                        val reset = CoroutineScope(Dispatchers.Default).launch { resetStore.clearRuntimeHistory() }
                        resets += reset
                        withContext(Dispatchers.Default) { withTimeoutOrNull(500L) { reset.join() } }
                        return row
                    }
                }
            val policyStore = DefaultRememberedNetworkPolicyStore(racingRecords, clock)
            val snapshot = policy(fingerprintHash = "reset-policy", status = RememberedNetworkPolicyStatusObserved)
            dao.upsertRememberedNetworkPolicy(snapshot)

            policyStore.recordFailure(policy = snapshot, failedAt = 40L, allowSuppression = false)
            resets.single().join()

            assertNull(dao.getRememberedNetworkPolicyById(snapshot.id))
        }

    private fun outboxMarker(sessionId: String) =
        DiagnosticsDurableStateEntity(
            key = "runtime_terminal_outbox:$sessionId",
            value = "runtime-events",
            updatedAt = 30L,
        )

    private fun policy(
        fingerprintHash: String,
        status: String,
    ) = RememberedNetworkPolicyEntity(
        id = 9L,
        fingerprintHash = fingerprintHash,
        mode = "vpn",
        summaryJson = "{}",
        proxyConfigJson = "{}",
        source = RememberedNetworkPolicySource.MANUAL_SESSION.encodeStorageValue(),
        status = status,
        firstObservedAt = 20L,
        updatedAt = 20L,
    )

    private fun finishedSession(id: String) =
        BypassUsageSessionEntity(
            id = id,
            startedAt = 20L,
            finishedAt = 30L,
            updatedAt = 30L,
            serviceMode = "VPN",
            approachProfileId = "profile",
            approachProfileName = "Profile",
            strategyId = "strategy",
            strategyLabel = "Strategy",
            strategyJson = "{}",
            networkType = "wifi",
            txBytes = 1L,
            rxBytes = 2L,
            totalErrors = 0L,
            routeChanges = 0L,
            restartCount = 0,
            endedReason = null,
        )

    private companion object {
        const val RacingWriters = 40
    }
}
