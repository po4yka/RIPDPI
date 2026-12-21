package com.poyka.ripdpi.service.testsupport

import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.RelayCredentialRecord
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.awg.AwgProfileEntity
import com.poyka.ripdpi.data.awg.AwgSecrets
import com.poyka.ripdpi.data.backup.BackupPrivateDataV1
import com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator
import com.poyka.ripdpi.data.mutation.SubscriptionAwgWrite
import com.poyka.ripdpi.data.profile.WarpCredentialStore
import com.poyka.ripdpi.data.profile.WarpCredentials
import com.poyka.ripdpi.data.profile.WarpEndpointCacheEntry
import com.poyka.ripdpi.data.profile.WarpEndpointStore
import com.poyka.ripdpi.data.profile.WarpProfile
import com.poyka.ripdpi.data.profile.WarpProfileStore
import com.poyka.ripdpi.data.profile.xray.XrayProviderSelectionRecord
import com.poyka.ripdpi.data.rollbackStoreMutation
import com.poyka.ripdpi.data.warp.DefaultWarpProfileId
import com.poyka.ripdpi.data.warp.WarpAccountKindConsumerFree
import com.poyka.ripdpi.data.warp.WarpScannerModeAutomatic
import com.poyka.ripdpi.data.warp.WarpSetupStateNotConfigured
import com.poyka.ripdpi.proto.AppSettings

internal class TestProfileMutationCoordinator(
    private val settings: AppSettingsRepository,
    private val profiles: WarpProfileStore,
    private val credentials: WarpCredentialStore,
    private val endpoints: WarpEndpointStore,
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

    private var mutationRevision = 0L

    override fun warpRuntimeRevision(profileId: String): Long = mutationRevision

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

    override suspend fun upsertWarp(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profile: WarpProfile,
        credentials: WarpCredentials,
        endpoints: List<WarpEndpointCacheEntry>,
        activate: Boolean,
        scannerMode: String,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome {
        val preimage = capturePreimage(profile.id)
        runCatching {
            profiles.save(profile)
            this.credentials.save(profile.id, credentials)
            this.endpoints.clearProfile(profile.id)
            endpoints.forEach { this.endpoints.save(it) }
            if (activate) {
                profiles.setActiveProfileId(profile.id)
                settings.update {
                    setWarpProfileId(profile.id)
                    setWarpAccountKind(profile.accountKind)
                    setWarpZeroTrustOrg(profile.zeroTrustOrg)
                    setWarpSetupState(profile.setupState)
                    setWarpLastScannerMode(scannerMode)
                }
            } else if (profiles.activeProfileId() == profile.id && settings.snapshot().warpProfileId == profile.id) {
                settings.update { setWarpAccountKind(profile.accountKind) }
            }
        }.exceptionOrNull()?.rollbackStoreMutation(
            { restoreProfile(profile.id, preimage) },
            { restoreCredentials(profile.id, preimage) },
            { restoreEndpoints(profile.id, preimage) },
            { profiles.setActiveProfileId(preimage.activeProfileId) },
            { settings.replace(preimage.settings) },
        )
        if (preimage.credentials != credentials || preimage.profile?.accountKind != profile.accountKind ||
            preimage.profile?.zeroTrustOrg != profile.zeroTrustOrg
        ) {
            mutationRevision += 1L
        }

        return com.poyka.ripdpi.data
            .testMutationOutcome(preparation.origin)
    }

    override suspend fun upsertWarpForRuntimeProvisioning(
        profile: com.poyka.ripdpi.data.profile.WarpProfile,
        credentials: com.poyka.ripdpi.data.profile.WarpCredentials,
        endpoints: List<com.poyka.ripdpi.data.profile.WarpEndpointCacheEntry>,
        activate: Boolean,
        scannerMode: String,
        expectedCredentials: com.poyka.ripdpi.data.profile.WarpCredentials,
        expectedRevision: Long,
    ): Boolean {
        if (mutationRevision != expectedRevision || this.credentials.load(profile.id) != expectedCredentials ||
            settings.snapshot().warpProfileId != profile.id
        ) {
            return false
        }
        upsertWarp(
            captureMutation(com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.InternalReconcile),
            profile,
            credentials,
            endpoints,
            activate,
            scannerMode,
        )
        return true
    }

    override suspend fun deleteWarp(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profileId: String,
        clearActive: Boolean,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome {
        if (clearActive) deactivateWarp(preparation, profileId)
        endpoints.clearProfile(profileId)
        credentials.clear(profileId)
        profiles.remove(profileId)

        return com.poyka.ripdpi.data
            .testMutationOutcome(preparation.origin)
    }

    override suspend fun deactivateWarp(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profileId: String,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome {
        if (profiles.activeProfileId() == profileId || settings.snapshot().warpProfileId == profileId) {
            profiles.setActiveProfileId(null)
            settings.update {
                setWarpProfileId(DefaultWarpProfileId)
                setWarpAccountKind(WarpAccountKindConsumerFree)
                setWarpZeroTrustOrg("")
                setWarpSetupState(WarpSetupStateNotConfigured)
                setWarpLastScannerMode(WarpScannerModeAutomatic)
            }
        }

        return com.poyka.ripdpi.data
            .testMutationOutcome(preparation.origin)
    }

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

    override suspend fun replacePrivateBackup(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        data: BackupPrivateDataV1,
    ) = unsupported()

    private suspend fun capturePreimage(profileId: String) =
        WarpPreimage(
            profile = profiles.load(profileId),
            credentials = credentials.load(profileId),
            endpoints = endpoints.loadAll(profileId),
            activeProfileId = profiles.activeProfileId(),
            settings = settings.snapshot(),
        )

    private suspend fun restoreProfile(
        profileId: String,
        preimage: WarpPreimage,
    ) {
        if (preimage.profile == null) profiles.remove(profileId) else profiles.save(preimage.profile)
    }

    private suspend fun restoreCredentials(
        profileId: String,
        preimage: WarpPreimage,
    ) {
        if (preimage.credentials ==
            null
        ) {
            credentials.clear(profileId)
        } else {
            credentials.save(profileId, preimage.credentials)
        }
    }

    private suspend fun restoreEndpoints(
        profileId: String,
        preimage: WarpPreimage,
    ) {
        endpoints.clearProfile(profileId)
        preimage.endpoints.forEach { endpoints.save(it) }
    }

    private fun unsupported(): Nothing = error("Unsupported test mutation family")
}

private data class WarpPreimage(
    val profile: WarpProfile?,
    val credentials: WarpCredentials?,
    val endpoints: List<WarpEndpointCacheEntry>,
    val activeProfileId: String?,
    val settings: AppSettings,
)
