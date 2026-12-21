package com.poyka.ripdpi.proxyimport.activation

import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.RelayCredentialRecord
import com.poyka.ripdpi.data.RelayCredentialStore
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.RelayProfileStore
import com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator
import com.poyka.ripdpi.data.mutation.SubscriptionAwgWrite
import com.poyka.ripdpi.data.profile.xray.XrayProviderSelectionRecord
import com.poyka.ripdpi.data.rollbackStoreMutation
import com.poyka.ripdpi.data.secret.loadReplaceableCredential
import com.poyka.ripdpi.proxyimport.FakeProxyGroupRepository

class TestDirectRelayProfileMutationCoordinator(
    private val profiles: RelayProfileStore,
    private val credentials: RelayCredentialStore,
    private val settings: AppSettingsRepository,
    private val groups: com.poyka.ripdpi.data.ProxyGroupRepository = FakeProxyGroupRepository(),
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

    val testAuthority =
        com.poyka.ripdpi.testsupport
            .testPauseAuthority()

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
        testAuthority.invalidateForMutation(
            preparation.origin,
            java.util.UUID
                .randomUUID()
                .toString(),
            preparation.expectedPauseAuthority,
        )

    override suspend fun captureMutation(origin: com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin) =
        com.poyka.ripdpi.data.profile
            .ProfileMutationPreparation(origin, testAuthority.reference())

    override fun warpRuntimeRevision(profileId: String): Long = 0L

    override suspend fun recover() = Unit

    override suspend fun <T> readRecovered(block: suspend () -> T): T = block()

    override suspend fun runReset(
        block: suspend (com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt) -> Unit,
    ): com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt {
        val receipt =
            com.poyka.ripdpi.testsupport
                .testPauseAuthority()
                .reserveStop()
        block(receipt)
        return receipt
    }

    override suspend fun upsertRelayEdit(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profile: com.poyka.ripdpi.data.RelayProfileRecord,
        credentials: com.poyka.ripdpi.data.RelayCredentialRecord,
        enabled: Boolean,
        settingsBaseImage: com.poyka.ripdpi.proto.AppSettings,
        settingsAfterImage: com.poyka.ripdpi.proto.AppSettings,
        expectedState: com.poyka.ripdpi.data.mutation.ExpectedRelayProfileState,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome =
        // Test boundary: the edit is written whole; the production writer merges it field by field.
        upsertRelay(
            preparation,
            profile,
            credentials,
            enabled = enabled,
            select = true,
            settingsAfterImage = settingsAfterImage,
            modeAfterImage = null,
            xraySelectionAfterImage = null,
            expectedState = expectedState,
        )

    override suspend fun upsertRelay(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profile: RelayProfileRecord,
        credentials: RelayCredentialRecord,
        enabled: Boolean,
        select: Boolean,
        settingsAfterImage: com.poyka.ripdpi.proto.AppSettings?,
        modeAfterImage: String?,
        xraySelectionAfterImage: com.poyka.ripdpi.data.profile.xray.XrayProviderSelectionRecord?,
        expectedState: com.poyka.ripdpi.data.mutation.ExpectedRelayProfileState?,
        importedGroup: com.poyka.ripdpi.data.ProxyGroup?,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome {
        if (expectedState != null) {
            require(
                profiles.load(profile.id) == expectedState.profile &&
                    loadReplaceableCredential { this.credentials.load(profile.id) } == expectedState.credentials,
            )
        }
        val outcome = commitMutationIntent(preparation)
        if (importedGroup != null &&
            outcome is com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome.Superseded
        ) {
            return outcome
        }
        val previousGroups = groups.list()
        val previousProfile = profiles.load(profile.id)
        val previousCredentials = loadReplaceableCredential { this.credentials.load(profile.id) }
        val previousSettings = settings.snapshot()
        try {
            importedGroup?.let { group ->
                groups.add(group)
            }
            profiles.save(profile)
            this.credentials.save(credentials)
            check(xraySelectionAfterImage == null || xraySelectionAfterImage == XrayProviderSelectionRecord()) {
                "Direct relay activation only supports the Native provider"
            }
            if (settingsAfterImage != null) {
                settings.replace(settingsAfterImage)
            } else if (select || modeAfterImage != null) {
                settings.update {
                    setRelayEnabled(enabled)
                    setRelayKind(profile.kind)
                    setRelayProfileId(profile.id)
                    setRelayServer(profile.server)
                    setRelayServerPort(profile.serverPort)
                    setRelayServerName(profile.serverName)
                    setRelayRealityPublicKey(profile.realityPublicKey)
                    setRelayRealityShortId(profile.realityShortId)
                    setRelayVlessTransport(profile.vlessTransport)
                    setRelayXhttpPath(profile.xhttpPath)
                    setRelayXhttpHost(profile.xhttpHost)
                    setRelayXhttpMode(profile.xhttpMode)
                    setRelayUdpEnabled(profile.udpEnabled)
                    setRelayMieruProtocol(profile.mieruProtocol)
                    setRelayMieruMultiplexing(profile.mieruMultiplexing)
                    setRelayMieruMtu(profile.mieruMtu)
                    setRelaySshAuthType(profile.sshAuthType)
                    setRelaySshHostKeyFingerprint(profile.sshHostKeyFingerprint)
                    setRelaySshStrictHostKey(profile.sshStrictHostKey)
                    modeAfterImage?.let(::setRipdpiMode)
                }
            }
        } catch (failure: Exception) {
            failure.rollbackStoreMutation(
                { if (previousProfile == null) profiles.clear(profile.id) else profiles.save(previousProfile) },
                {
                    if (previousCredentials ==
                        null
                    ) {
                        this.credentials.clear(profile.id)
                    } else {
                        this.credentials.save(previousCredentials)
                    }
                },
                { settings.replace(previousSettings) },
                { groups.compensateReplacement(previousGroups) },
            )
        }

        return outcome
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
        profile: com.poyka.ripdpi.data.awg.AwgProfileEntity,
        secrets: com.poyka.ripdpi.data.awg.AwgSecrets,
    ) = unsupported()

    override suspend fun deleteAwg(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profileId: String,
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

    private fun unsupported(): Nothing = error("Only Relay mutations are supported")
}
