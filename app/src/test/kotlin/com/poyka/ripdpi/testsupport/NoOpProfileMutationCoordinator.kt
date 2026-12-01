package com.poyka.ripdpi.testsupport

import com.poyka.ripdpi.data.RelayCredentialRecord
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.awg.AwgProfileEntity
import com.poyka.ripdpi.data.awg.AwgSecrets
import com.poyka.ripdpi.data.backup.BackupPrivateDataV1
import com.poyka.ripdpi.data.mutation.ExpectedRelayProfileState
import com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator
import com.poyka.ripdpi.data.profile.WarpCredentials
import com.poyka.ripdpi.data.profile.WarpEndpointCacheEntry
import com.poyka.ripdpi.data.profile.WarpProfile
import com.poyka.ripdpi.data.profile.xray.XrayProviderSelectionRecord
import com.poyka.ripdpi.proto.AppSettings

object NoOpProfileMutationCoordinator : ProfileMutationCoordinator {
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
        update: AppSettings.Builder.() -> Unit,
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

    override suspend fun recover() = Unit

    override suspend fun <T> readRecovered(block: suspend () -> T): T = block()

    override suspend fun runReset(
        block: suspend (com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt) -> Unit,
    ): com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt {
        val receipt =
            com.poyka.ripdpi.data
                .testPauseAuthority()
                .reserveStop()
        block(receipt)
        return receipt
    }

    override suspend fun commitSubscriptionRefresh(
        expected: com.poyka.ripdpi.data.ProxyGroup,
        prepare: suspend () -> com.poyka.ripdpi.data.mutation.PreparedSubscriptionRefresh,
    ): Boolean = error("Subscription commit is outside this test boundary")

    override suspend fun upsertAwg(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profile: AwgProfileEntity,
        secrets: AwgSecrets,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome =
        com.poyka.ripdpi.data
            .testMutationOutcome(preparation.origin)

    override suspend fun deleteAwg(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profileId: String,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome =
        com.poyka.ripdpi.data
            .testMutationOutcome(preparation.origin)

    override suspend fun upsertRelayEdit(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profile: com.poyka.ripdpi.data.RelayProfileRecord,
        credentials: com.poyka.ripdpi.data.RelayCredentialRecord,
        enabled: Boolean,
        settingsBaseImage: com.poyka.ripdpi.proto.AppSettings,
        settingsAfterImage: com.poyka.ripdpi.proto.AppSettings,
        expectedState: com.poyka.ripdpi.data.mutation.ExpectedRelayProfileState,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome =
        com.poyka.ripdpi.data
            .testMutationOutcome(preparation.origin)

    override suspend fun upsertRelay(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profile: RelayProfileRecord,
        credentials: RelayCredentialRecord,
        enabled: Boolean,
        select: Boolean,
        settingsAfterImage: AppSettings?,
        modeAfterImage: String?,
        xraySelectionAfterImage: XrayProviderSelectionRecord?,
        expectedState: ExpectedRelayProfileState?,
        importedGroup: com.poyka.ripdpi.data.ProxyGroup?,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome =
        com.poyka.ripdpi.data
            .testMutationOutcome(preparation.origin)

    override suspend fun upsertWarp(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profile: WarpProfile,
        credentials: WarpCredentials,
        endpoints: List<WarpEndpointCacheEntry>,
        activate: Boolean,
        scannerMode: String,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome =
        com.poyka.ripdpi.data
            .testMutationOutcome(preparation.origin)

    override suspend fun upsertWarpForRuntimeProvisioning(
        profile: com.poyka.ripdpi.data.profile.WarpProfile,
        credentials: com.poyka.ripdpi.data.profile.WarpCredentials,
        endpoints: List<com.poyka.ripdpi.data.profile.WarpEndpointCacheEntry>,
        activate: Boolean,
        scannerMode: String,
        expectedCredentials: com.poyka.ripdpi.data.profile.WarpCredentials,
        expectedRevision: Long,
    ): Boolean = error("Unexpected runtime provisioning in no-op test coordinator")

    override suspend fun deleteWarp(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profileId: String,
        clearActive: Boolean,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome =
        com.poyka.ripdpi.data
            .testMutationOutcome(preparation.origin)

    override suspend fun deactivateWarp(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profileId: String,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome =
        com.poyka.ripdpi.data
            .testMutationOutcome(preparation.origin)

    override suspend fun replacePrivateBackup(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        data: BackupPrivateDataV1,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome =
        com.poyka.ripdpi.data
            .testMutationOutcome(preparation.origin)
}
