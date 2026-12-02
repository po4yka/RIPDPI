package com.poyka.ripdpi.subscription.selector.probe

import com.poyka.ripdpi.activities.TestEmptyProxyGroupRepository
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.data.ProxyGroupType
import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.data.SelectorFailover
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.data.runtime.state.AppliedRuntimeConfiguration
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplyReason
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationDns
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationSelection
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationStrategy
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.service.runtime.activation.CandidateRelayProbeEnvironment
import com.poyka.ripdpi.subscription.selector.TestPhysicalNetworkEvidence
import com.poyka.ripdpi.subscription.selector.policy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectorProbeScopeTest {
    private val physical = TestPhysicalNetworkEvidence()

    @Test
    fun `a group whose member carries no traffic has no probe scope`() =
        runTest {
            val group = group()
            val groups =
                object : ProxyGroupRepository by TestEmptyProxyGroupRepository {
                    override suspend fun list(): List<ProxyGroup> = listOf(group)
                }
            var carrying: String? = null
            val provider =
                CurrentSelectorProbeScopeProvider(groups, network(), { environment() }, { physical.capture() }, {
                    it == carrying
                })

            assertNull(provider.capture(group))
            carrying = "another-group"
            assertNull(provider.capture(group))
            carrying = group.id
            assertEquals(group.members, provider.capture(group)?.members)
        }

    @Test
    fun `actual group member credentials policy classification and existence fence old input`() =
        runTest {
            val group = group()
            var current = group
            var present = true
            val groups =
                object : ProxyGroupRepository by TestEmptyProxyGroupRepository {
                    override suspend fun list(): List<ProxyGroup> = if (present) listOf(current) else emptyList()
                }
            val provider =
                CurrentSelectorProbeScopeProvider(
                    groups,
                    network(),
                    { environment() },
                    { physical.capture() },
                    { true },
                )
            val original = provider.capture(group)
            current = group.copy(name = "new display name")
            assertEquals(original, provider.capture(group))
            current =
                group.copy(
                    members =
                        listOf(
                            (group.members.single() as ProxyProfile.Trojan).copy(password = "changed-fixture"),
                        ),
                )
            assertNull(provider.capture(group))
            current = group.copy(failover = group.failover?.copy(probeUrl = "https://changed.example"))
            assertNull(provider.capture(group))
            current = group.copy(cloudflareMemberIds = setOf("member"))
            assertNull(provider.capture(group))
            current = group
            present = false
            assertNull(provider.capture(group))
        }

    @Test
    fun `same remembered network with different underlay generation invalidates evidence`() =
        runTest {
            val group = group()
            val groups =
                object : ProxyGroupRepository by TestEmptyProxyGroupRepository {
                    override suspend fun list() = listOf(group)
                }
            var fingerprint = fingerprint(1)
            val provider =
                CurrentSelectorProbeScopeProvider(
                    groups,
                    object : NetworkFingerprintProvider {
                        override fun capture() = fingerprint
                    },
                    { environment() },
                    { physical.capture() },
                    { true },
                )
            val original = requireNotNull(provider.capture(group))
            org.junit.Assert.assertTrue(provider.isCurrent(original))
            fingerprint = fingerprint(2)
            org.junit.Assert.assertFalse(provider.isCurrent(original))
            val changed = requireNotNull(provider.capture(group))
            assertEquals(original.networkScope, changed.networkScope)
            assertNotEquals(original, changed)
        }

    @Test
    fun `a payload scope is current only while its applied VPN route is`() =
        runTest {
            val group = group().copy(failover = SelectorFailover("https://probe.example", 10, 50, policy()))
            val groups =
                object : ProxyGroupRepository by TestEmptyProxyGroupRepository {
                    override suspend fun list() = listOf(group)
                }
            val selection = RuntimeConfigurationSelection("relay", selectorGroupId = "g", selectorMemberId = "member")
            val path =
                SelectorVpnPath(
                    AppliedRuntimeConfiguration(
                        runtimeId = "runtime",
                        revision = 1L,
                        appliedAt = 0L,
                        mode = Mode.VPN,
                        requestedSelection = selection,
                        effectiveSelection = selection,
                        dns = RuntimeConfigurationDns("plain_udp", "system"),
                        strategy = RuntimeConfigurationStrategy(enabled = false),
                        reason = RuntimeConfigurationApplyReason.InitialStart,
                    ),
                    null,
                )
            var routeCurrent = true
            val provider =
                CurrentSelectorProbeScopeProvider(
                    groups,
                    network(),
                    { environment() },
                    { physical.capture() },
                    { true },
                    captureVpnPath = { path },
                    isVpnPathCurrent = { it == path && routeCurrent },
                )
            val scope = requireNotNull(provider.capture(group))
            assertEquals(path, scope.vpnPath)
            assertTrue(provider.isCurrent(scope))
            routeCurrent = false
            assertFalse(provider.isCurrent(scope))
        }

    @Test
    fun `absent network refuses to create payload evidence`() =
        runTest {
            val group = group()
            val groups =
                object : ProxyGroupRepository by TestEmptyProxyGroupRepository {
                    override suspend fun list() = listOf(group)
                }
            val provider =
                CurrentSelectorProbeScopeProvider(
                    groups,
                    object : NetworkFingerprintProvider {
                        override fun capture(): NetworkFingerprint? = null
                    },
                    { environment() },
                    { physical.capture() },
                    { true },
                )
            assertNull(provider.capture(group))
        }

    @Test
    fun `network callback during suspending environment capture cannot issue a stale scope`() =
        runTest {
            val group = group()
            val groups =
                object : ProxyGroupRepository by TestEmptyProxyGroupRepository {
                    override suspend fun list() = listOf(group)
                }
            val changing = TestPhysicalNetworkEvidence()
            val provider =
                CurrentSelectorProbeScopeProvider(
                    groups,
                    network(),
                    {
                        changing.change()
                        environment()
                    },
                    { changing.capture() },
                    { true },
                )
            assertNull(provider.capture(group))
        }

    private fun group() =
        ProxyGroup(
            "g",
            "name",
            ProxyGroupType.SUBSCRIPTION,
            0,
            isSelector = true,
            members = listOf(ProxyProfile.Trojan("member", "name", "g", "endpoint.example", 443, "fixture")),
            failover = SelectorFailover("https://probe.example", 10, 50),
        )

    private fun network() =
        object : NetworkFingerprintProvider {
            override fun capture() = fingerprint(1)
        }

    private fun fingerprint(generation: Long) =
        NetworkFingerprint(
            "wifi",
            true,
            false,
            "system",
            listOf("192.0.2.53"),
            directDnsUnderlayGeneration = generation,
        )

    private fun environment() =
        CandidateRelayProbeEnvironment(
            false,
            "chrome_stable",
            emptyMap(),
            false,
            false,
        )
}
