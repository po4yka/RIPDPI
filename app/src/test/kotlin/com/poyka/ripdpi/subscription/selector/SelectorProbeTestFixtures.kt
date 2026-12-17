package com.poyka.ripdpi.subscription.selector

import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupType
import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.data.SelectorFailover
import com.poyka.ripdpi.data.profile.quality.PayloadFailoverPolicy
import com.poyka.ripdpi.data.profile.quality.PayloadProbePurpose
import com.poyka.ripdpi.data.profile.quality.ProfileQualityBudget
import com.poyka.ripdpi.data.profile.quality.ProfileQualityReason
import com.poyka.ripdpi.data.profile.selector.SelectorSelectionSnapshot
import com.poyka.ripdpi.data.profile.selector.SelectorSelectionStore
import com.poyka.ripdpi.platform.SystemAppClock
import com.poyka.ripdpi.subscription.selector.probe.SelectorProbeScope
import com.poyka.ripdpi.subscription.selector.probe.SelectorProbeScopeProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map

@Suppress("UnusedParameter")
internal fun admitTestPayloadPass(
    groupId: String,
    policy: PayloadFailoverPolicy,
    purpose: PayloadProbePurpose,
): ProfileQualityBudget =
    ProfileQualityBudget(
        groupId,
        policy.reservedQualityPassBytes(),
        0,
        Long.MAX_VALUE,
        null,
        ProfileQualityReason.Verified,
    )

internal fun selectorTestScope(group: ProxyGroup) =
    SelectorProbeScope(
        group.members,
        group.failover,
        group.cloudflareMemberIds,
        group.memberHealth,
        "opaque-test-network",
        1L,
        TestPhysicalNetworkEvidence().capture(),
        com.poyka.ripdpi.service.runtime.activation.CandidateRelayProbeEnvironment(
            false,
            "chrome_stable",
            emptyMap(),
            false,
            false,
        ),
    )

internal fun selectorTestMember(id: String) =
    ProxyProfile.Trojan(
        id = id,
        displayName = id,
        groupId = "g",
        server = "$id.example.com",
        serverPort = 443,
        password = "pw",
    )

internal fun selectorTestGroup(
    members: List<ProxyProfile>,
    intervalSeconds: Int = 10,
    toleranceMs: Int = 50,
) = ProxyGroup(
    id = "g",
    name = "Group",
    type = ProxyGroupType.SUBSCRIPTION,
    order = 0,
    isSelector = true,
    members = members,
    failover =
        SelectorFailover(
            probeUrl = "https://probe",
            intervalSeconds = intervalSeconds,
            toleranceMs = toleranceMs,
        ),
)

internal class ProbeTestSelectionStore : SelectorSelectionStore {
    override fun manualReceipt(groupId: String): com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt? = null

    override suspend fun selectReserved(
        groupId: String,
        profileId: String,
        receipt: com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt,
    ): Boolean = error("Reserved activation is outside this fixture's scenario")

    private val flows = HashMap<String, MutableStateFlow<String?>>()
    private val manual = mutableSetOf<String>()
    private val revisions = mutableMapOf<String, Long>()

    fun set(
        groupId: String,
        profileId: String?,
    ) = write(groupId, profileId, false)

    override fun selectedProfileId(groupId: String): StateFlow<String?> = flowFor(groupId).asStateFlow()

    override fun invalidatePendingSelection(groupId: String) {
        revisions[groupId] = (revisions[groupId] ?: 0L) + 1L
    }

    override suspend fun snapshot(groupId: String): SelectorSelectionSnapshot =
        SelectorSelectionSnapshot(flowFor(groupId).value, groupId in manual, revisions[groupId] ?: 0L)

    override suspend fun selectAutomatically(
        groupId: String,
        expected: SelectorSelectionSnapshot,
        profileId: String,
        isCurrent: () -> Boolean,
    ): Boolean {
        if (groupId in manual || snapshot(groupId) != expected || !isCurrent()) return false
        write(groupId, profileId, false)
        return true
    }

    override fun selection(groupId: String) =
        flowFor(groupId).map { SelectorSelectionSnapshot(it, groupId in manual, revisions[groupId] ?: 0L) }

    override suspend fun resumeAutomatic(groupId: String) = write(groupId, flowFor(groupId).value, false)

    override suspend fun select(
        groupId: String,
        profileId: String,
    ) = write(groupId, profileId, true)

    override suspend fun clearSelection(groupId: String) = write(groupId, null, false)

    private fun write(
        groupId: String,
        profileId: String?,
        isManual: Boolean,
    ) {
        if (isManual) manual.add(groupId) else manual.remove(groupId)
        revisions[groupId] = (revisions[groupId] ?: 0L) + 1L
        flowFor(groupId).value = profileId
    }

    private fun flowFor(groupId: String): MutableStateFlow<String?> = flows.getOrPut(groupId) { MutableStateFlow(null) }
}

internal fun selectorTestProber(
    store: SelectorSelectionStore,
    probe: MemberLatencyProbe,
) = SelectorUrltestProber(
    store,
    probe,
    SelectorProbeScopeProvider { group -> selectorTestScope(group) },
    monotonicMillis = { SystemAppClock.nanoTime() / 1_000_000L },
    wallClockMillis = SystemAppClock::wallMillis,
    reserveBudget = ::admitTestPayloadPass,
)

internal class FixedMemberLatencyProbe(
    private val latencies: Map<String, Long?>,
) : MemberLatencyProbe {
    override suspend fun measure(
        profile: ProxyProfile,
        target: MemberProbeTarget,
    ): MemberProbeResult? = latencies[profile.id]?.let { MemberProbeResult(it) }
}
