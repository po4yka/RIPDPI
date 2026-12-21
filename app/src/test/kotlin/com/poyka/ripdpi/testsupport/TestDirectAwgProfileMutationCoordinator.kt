package com.poyka.ripdpi.testsupport

import com.poyka.ripdpi.data.awg.AwgCredentialStore
import com.poyka.ripdpi.data.awg.AwgProfileDao
import com.poyka.ripdpi.data.awg.AwgProfileEntity
import com.poyka.ripdpi.data.awg.AwgSecrets
import com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator
import com.poyka.ripdpi.data.mutation.SubscriptionAwgWrite
import com.poyka.ripdpi.data.rollbackStoreMutation

class TestDirectAwgProfileMutationCoordinator(
    private val dao: AwgProfileDao,
    private val credentials: AwgCredentialStore,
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
        testMutationOutcome(preparation.origin)

    override suspend fun captureMutation(origin: com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin) =
        com.poyka.ripdpi.data.profile
            .ProfileMutationPreparation(
                origin,
                testPauseAuthority()
                    .reference(),
            )

    override fun warpRuntimeRevision(profileId: String): Long = 0L

    override suspend fun recover() = Unit

    override suspend fun <T> readRecovered(block: suspend () -> T): T = block()

    override suspend fun runReset(
        block: suspend (com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt) -> Unit,
    ): com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt {
        val receipt =
            testPauseAuthority()
                .reserveStop()
        block(receipt)
        return receipt
    }

    override suspend fun importSubscriptionAwg(
        prepare: suspend () -> List<SubscriptionAwgWrite>,
    ): List<SubscriptionAwgWrite> =
        prepare().also { writes ->
            val preparation =
                captureMutation(com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.SubscriptionRefresh)
            writes.forEach { upsertAwg(preparation, it.profile, it.secrets) }
        }

    override suspend fun commitSubscriptionRefresh(
        expected: com.poyka.ripdpi.data.ProxyGroup,
        prepare: suspend () -> com.poyka.ripdpi.data.mutation.PreparedSubscriptionRefresh,
    ): Boolean = error("Subscription commit is outside this test boundary")

    override suspend fun upsertAwg(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profile: AwgProfileEntity,
        secrets: AwgSecrets,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome {
        val previousProfile = dao.getProfile(profile.id)
        val previousSecrets = credentials.load(profile.id)
        runCatching {
            credentials.save(profile.id, secrets)
            dao.upsertProfile(profile)
        }.exceptionOrNull()?.rollbackStoreMutation(
            {
                if (previousSecrets ==
                    null
                ) {
                    credentials.clear(profile.id)
                } else {
                    credentials.save(profile.id, previousSecrets)
                }
            },
            {
                if (previousProfile == null) {
                    dao.getProfile(profile.id)?.let { dao.deleteProfile(it) }
                } else {
                    dao.upsertProfile(previousProfile)
                }
            },
        )

        return testMutationOutcome(preparation.origin)
    }

    override suspend fun deleteAwg(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profileId: String,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome {
        credentials.clear(profileId)
        dao.getProfile(profileId)?.let { dao.deleteProfile(it) }

        return testMutationOutcome(preparation.origin)
    }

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
        profile: com.poyka.ripdpi.data.RelayProfileRecord,
        credentials: com.poyka.ripdpi.data.RelayCredentialRecord,
        enabled: Boolean,
        select: Boolean,
        settingsAfterImage: com.poyka.ripdpi.proto.AppSettings?,
        modeAfterImage: String?,
        xraySelectionAfterImage: com.poyka.ripdpi.data.profile.xray.XrayProviderSelectionRecord?,
        expectedState: com.poyka.ripdpi.data.mutation.ExpectedRelayProfileState?,
        importedGroup: com.poyka.ripdpi.data.ProxyGroup?,
    ) = unsupported()

    override suspend fun upsertWarp(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profile: com.poyka.ripdpi.data.profile.WarpProfile,
        credentials: com.poyka.ripdpi.data.profile.WarpCredentials,
        endpoints: List<com.poyka.ripdpi.data.profile.WarpEndpointCacheEntry>,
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
        data: com.poyka.ripdpi.data.backup.BackupPrivateDataV1,
    ) = unsupported()

    private fun unsupported(): Nothing = error("Only AWG mutations are supported")
}
