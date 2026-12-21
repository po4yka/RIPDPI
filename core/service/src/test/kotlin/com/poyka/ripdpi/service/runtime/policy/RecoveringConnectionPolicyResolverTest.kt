package com.poyka.ripdpi.service.runtime.policy

import com.poyka.ripdpi.data.RelayCredentialRecord
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.awg.AwgProfileEntity
import com.poyka.ripdpi.data.awg.AwgSecrets
import com.poyka.ripdpi.data.backup.BackupPrivateDataV1
import com.poyka.ripdpi.data.dns.TemporaryResolverOverride
import com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator
import com.poyka.ripdpi.data.mutation.SubscriptionAwgWrite
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.profile.WarpCredentials
import com.poyka.ripdpi.data.profile.WarpEndpointCacheEntry
import com.poyka.ripdpi.data.profile.WarpProfile
import com.poyka.ripdpi.data.profile.xray.XrayProviderSelectionRecord
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolution
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolver
import com.poyka.ripdpi.service.testsupport.sampleFingerprint
import com.poyka.ripdpi.service.testsupport.sampleResolution
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveringConnectionPolicyResolverTest {
    @Test
    fun `recovery completes before policy resolution and arguments are forwarded`() =
        runTest {
            val events = mutableListOf<String>()
            val fingerprint = sampleFingerprint()
            val expected = sampleResolution(mode = Mode.Proxy)
            val delegate =
                object : ConnectionPolicyResolver {
                    override suspend fun resolve(
                        mode: Mode,
                        resolverOverride: TemporaryResolverOverride?,
                        fingerprint: NetworkFingerprint?,
                        handoverClassification: String?,
                    ): ConnectionPolicyResolution {
                        events += "resolve:$mode:${fingerprint?.transport}:$handoverClassification"
                        return expected
                    }
                }
            val resolver =
                RecoveringConnectionPolicyResolver(
                    delegate = delegate,
                    profileMutations = RecoveryOnlyProfileMutationCoordinator { events += "recover" },
                )

            val actual =
                resolver.resolve(
                    mode = Mode.Proxy,
                    fingerprint = fingerprint,
                    handoverClassification = "transport_switch",
                )

            assertEquals(expected, actual)
            assertEquals(listOf("recover", "resolve:Proxy:${fingerprint.transport}:transport_switch"), events)
        }

    @Test
    fun `recovery failure prevents stale policy resolution`() =
        runTest {
            var delegateCalls = 0
            val resolver =
                RecoveringConnectionPolicyResolver(
                    delegate = countingDelegate { delegateCalls += 1 },
                    profileMutations = RecoveryOnlyProfileMutationCoordinator { error("recovery failed") },
                )

            val failure = runCatching { resolver.resolve(Mode.VPN) }.exceptionOrNull()

            assertTrue(failure is IllegalStateException)
            assertEquals(0, delegateCalls)
        }

    @Test
    fun `recovery cancellation prevents policy resolution and propagates`() =
        runTest {
            var delegateCalls = 0
            val resolver =
                RecoveringConnectionPolicyResolver(
                    delegate = countingDelegate { delegateCalls += 1 },
                    profileMutations = RecoveryOnlyProfileMutationCoordinator { throw CancellationException("stop") },
                )

            val failure = runCatching { resolver.resolve(Mode.Proxy) }.exceptionOrNull()

            assertTrue(failure is CancellationException)
            assertEquals(0, delegateCalls)
        }

    @Test
    fun `preflight recovers profiles before its pure delegate and preserves failure cancellation`() =
        runTest {
            val events = mutableListOf<String>()
            val expected = sampleResolution(mode = Mode.VPN)
            val delegate =
                object : ConnectionPolicyResolver {
                    override suspend fun resolve(
                        mode: Mode,
                        resolverOverride: TemporaryResolverOverride?,
                        fingerprint: NetworkFingerprint?,
                        handoverClassification: String?,
                    ): ConnectionPolicyResolution = error("Preflight must not activate runtime policy")

                    override suspend fun resolveForPreflight(mode: Mode): ConnectionPolicyResolution {
                        assertEquals(Mode.VPN, mode)
                        events += "preflight"
                        return expected
                    }
                }
            val resolver =
                RecoveringConnectionPolicyResolver(
                    delegate,
                    RecoveryOnlyProfileMutationCoordinator {
                        events +=
                            "recover"
                    },
                )
            assertSame(expected, resolver.resolveForPreflight(Mode.VPN))
            assertEquals(listOf("recover", "preflight"), events)
            for (failure in listOf(IllegalStateException("recovery failed"), CancellationException("stop"))) {
                events.clear()
                val failed =
                    RecoveringConnectionPolicyResolver(
                        delegate,
                        RecoveryOnlyProfileMutationCoordinator { throw failure },
                    )
                assertSame(failure, runCatching { failed.resolveForPreflight(Mode.VPN) }.exceptionOrNull())
                assertTrue(events.isEmpty())
            }
        }

    private fun countingDelegate(onResolve: () -> Unit): ConnectionPolicyResolver =
        object : ConnectionPolicyResolver {
            override suspend fun resolve(
                mode: Mode,
                resolverOverride: TemporaryResolverOverride?,
                fingerprint: NetworkFingerprint?,
                handoverClassification: String?,
            ): ConnectionPolicyResolution {
                onResolve()
                return sampleResolution(mode = mode)
            }
        }
}

internal class RecoveryOnlyProfileMutationCoordinator(
    private val recovery: suspend () -> Unit,
) : ProfileMutationCoordinator {
    override suspend fun restoreBackup(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        groups: List<com.poyka.ripdpi.data.ProxyGroup>?,
        rules: List<com.poyka.ripdpi.data.rules.RuleEntity>?,
        settings: com.poyka.ripdpi.proto.AppSettings?,
        privateData: com.poyka.ripdpi.data.backup.BackupPrivateDataV1?,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome =
        error("Backup restore is outside this test boundary")

    override suspend fun prepareStandaloneSelectionForStart(
        guard: com.poyka.ripdpi.data.profile.ProfileTransactionGuard,
        update: com.poyka.ripdpi.proto.AppSettings.Builder.() -> Unit,
    ): Boolean = error("Standalone preparation is outside this test boundary")

    override suspend fun <T> mutateCatalog(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        block: suspend () -> T,
    ): T {
        check(
            commitMutationIntent(preparation) != com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome.Superseded,
        )
        return block()
    }

    override suspend fun <T> mutateReservedCatalog(
        receipt: com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt,
        block: suspend () -> T,
    ): T = block()

    override suspend fun activateSelector(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        groupId: String,
        memberId: String,
        choice: com.poyka.ripdpi.data.profile.selector.SelectorChoicePersistence,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome {
        val outcome = commitMutationIntent(preparation)
        val receipt =
            (outcome as? com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome.Reserved)?.receipt
                as? com.poyka.ripdpi.data.runtime.state.ProfileActivationReceipt
        if (receipt != null) {
            choice.commitMember(
                groupId,
                memberId,
                com.poyka.ripdpi.data.profile.selector.SelectorChoiceOrigin
                    .Manual(receipt),
            )
        }
        return outcome
    }

    override suspend fun commitMutationIntent(preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation) =
        com.poyka.ripdpi.data
            .testMutationOutcome(preparation.origin)

    override suspend fun captureMutation(origin: com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin) =
        com.poyka.ripdpi.data.profile
            .ProfileMutationPreparation(
                origin,
                com.poyka.ripdpi.data
                    .testPauseAuthority()
                    .reference(),
            )

    override fun warpRuntimeRevision(profileId: String): Long = 0L

    override suspend fun recover() = recovery()

    override suspend fun <T> readRecovered(block: suspend () -> T): T {
        recover()
        return block()
    }

    override suspend fun runReset(block: suspend (com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt) -> Unit) =
        unsupported()

    override suspend fun activateStandaloneAwg(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profileId: String,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome =
        error("Standalone activation is outside this test boundary")

    override suspend fun compensateStandaloneAwg(
        receipt: com.poyka.ripdpi.data.runtime.state.ProfileActivationReceipt,
        expectedProfileId: String,
    ): Boolean = error("Standalone compensation is outside this test boundary")

    override suspend fun clearStandaloneAwg(
        receipt: com.poyka.ripdpi.data.runtime.state.RuntimeStopReceipt,
        expectedProfileId: String,
    ): Boolean = error("Standalone deactivation is outside this test boundary")

    override suspend fun importSubscriptionAwg(
        prepare: suspend () -> List<SubscriptionAwgWrite>,
    ): List<SubscriptionAwgWrite> = error("Subscription import is outside this test boundary")

    override suspend fun commitSubscriptionRefresh(
        expected: com.poyka.ripdpi.data.ProxyGroup,
        prepare: suspend () -> com.poyka.ripdpi.data.mutation.PreparedSubscriptionRefresh,
    ): Boolean = error("Subscription commit is outside this test boundary")

    override suspend fun upsertAwg(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profile: AwgProfileEntity,
        secrets: AwgSecrets,
    ) = unsupported()

    override suspend fun deleteAwg(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profileId: String,
    ) = unsupported()

    override suspend fun upsertRelayEdit(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profile: com.poyka.ripdpi.data.RelayProfileRecord,
        credentials: com.poyka.ripdpi.data.RelayCredentialRecord,
        enabled: Boolean,
        settingsBaseImage: com.poyka.ripdpi.proto.AppSettings,
        settingsAfterImage: com.poyka.ripdpi.proto.AppSettings,
        expectedState: com.poyka.ripdpi.data.mutation.ExpectedRelayProfileState,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome = unsupported()

    override suspend fun upsertRelay(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profile: RelayProfileRecord,
        credentials: RelayCredentialRecord,
        enabled: Boolean,
        select: Boolean,
        settingsAfterImage: AppSettings?,
        modeAfterImage: String?,
        xraySelectionAfterImage: XrayProviderSelectionRecord?,
        expectedState: com.poyka.ripdpi.data.mutation.ExpectedRelayProfileState?,
        importedGroup: com.poyka.ripdpi.data.ProxyGroup?,
    ) = unsupported()

    override suspend fun upsertWarp(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profile: WarpProfile,
        credentials: WarpCredentials,
        endpoints: List<WarpEndpointCacheEntry>,
        activate: Boolean,
        scannerMode: String,
    ) = unsupported()

    override suspend fun upsertWarpForRuntimeProvisioning(
        profile: com.poyka.ripdpi.data.profile.WarpProfile,
        credentials: com.poyka.ripdpi.data.profile.WarpCredentials,
        endpoints: List<com.poyka.ripdpi.data.profile.WarpEndpointCacheEntry>,
        activate: Boolean,
        scannerMode: String,
        expectedCredentials: com.poyka.ripdpi.data.profile.WarpCredentials,
        expectedRevision: Long,
    ): Boolean = unsupported()

    override suspend fun deleteWarp(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profileId: String,
        clearActive: Boolean,
    ) = unsupported()

    override suspend fun deactivateWarp(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profileId: String,
    ) = unsupported()

    override suspend fun replacePrivateBackup(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        data: BackupPrivateDataV1,
    ) = unsupported()

    private fun unsupported(): Nothing = error("unsupported test mutation")
}
