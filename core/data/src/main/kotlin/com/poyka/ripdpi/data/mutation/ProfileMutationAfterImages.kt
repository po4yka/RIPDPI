package com.poyka.ripdpi.data.mutation

import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.RelayCredentialRecord
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.awg.AwgProfileEntity
import com.poyka.ripdpi.data.awg.AwgSecrets
import com.poyka.ripdpi.data.backup.BackupPrivateDataV1
import com.poyka.ripdpi.data.database.ProfileRows
import com.poyka.ripdpi.data.persistence.mergeChangedSettingsFields
import com.poyka.ripdpi.data.profile.ProfileMutationFamily
import com.poyka.ripdpi.data.profile.WarpCredentials
import com.poyka.ripdpi.data.profile.WarpEndpointCacheEntry
import com.poyka.ripdpi.data.profile.WarpProfile
import com.poyka.ripdpi.data.profile.xray.XrayProfileRecordPair
import com.poyka.ripdpi.data.profile.xray.XrayProviderSelectionRecord
import com.poyka.ripdpi.data.runtime.PauseIntentAuthority
import com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef
import com.poyka.ripdpi.data.runtime.state.ProfileActivationReceipt
import com.poyka.ripdpi.data.runtime.state.RuntimeCommandOrigin
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.warp.DefaultWarpProfileId
import com.poyka.ripdpi.data.warp.WarpAccountKindConsumerFree
import com.poyka.ripdpi.data.warp.WarpScannerModeAutomatic
import com.poyka.ripdpi.data.warp.WarpSetupStateNotConfigured
import com.poyka.ripdpi.data.warp.normalizeWarpAccountKind
import com.poyka.ripdpi.data.warp.normalizeWarpScannerMode
import com.poyka.ripdpi.data.warp.normalizeWarpSetupState
import com.poyka.ripdpi.proto.AppSettings
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Base64

/** Pure conversion of captured mutation input into one transaction's immutable values. */
internal class ProfileMutationIntentProjection {
    fun relayUpsertIntent(
        profile: RelayProfileRecord,
        credentials: RelayCredentialRecord,
        enabled: Boolean,
        select: Boolean,
        settingsAfterImage: AppSettings?,
        modeAfterImage: String?,
        xraySelectionAfterImage: XrayProviderSelectionRecord?,
        clearSelectorOwnership: Boolean,
        settingsBaseImage: AppSettings? = null,
        importedGroup: ProxyGroup? = null,
    ) = RelayUpsertIntent(
        profile = profile,
        credentials = credentials,
        enabled = enabled,
        select = select,
        settingsAfterImageBase64 = settingsAfterImage?.toByteArray()?.let(Base64.getEncoder()::encodeToString),
        settingsBaseImageBase64 = settingsBaseImage?.toByteArray()?.let(Base64.getEncoder()::encodeToString),
        modeAfterImage = modeAfterImage,
        xraySelectionAfterImage = xraySelectionAfterImage,
        clearSelectorOwnership = clearSelectorOwnership,
        importedGroup = importedGroup,
    )

    fun measuredIntent(
        payload: ProfileUtilitySelectionPayload,
        mode: Mode,
    ): ProfileMutationIntent =
        when (payload) {
            is ProfileUtilitySelectionPayload.Native -> {
                RelayUpsertIntent(
                    payload.profile,
                    payload.credentials,
                    true,
                    true,
                    modeAfterImage = mode.preferenceValue,
                    xraySelectionAfterImage = XrayProviderSelectionRecord(),
                    clearSelectorOwnership = true,
                )
            }

            is ProfileUtilitySelectionPayload.Selector -> {
                SelectorSelectIntent(
                    payload.groupId,
                    payload.memberId,
                    mode.preferenceValue,
                )
            }

            is ProfileUtilitySelectionPayload.Xray -> {
                XrayProviderSelectIntent(
                    selection =
                        XrayProviderSelectionRecord(
                            XrayProviderSelectionRecord.ProviderKindXray,
                            payload.profileId,
                        ),
                    modeAfterImage = mode.preferenceValue,
                )
            }
        }
}

internal class ProfileMutationRowWriter(
    private val rows: com.poyka.ripdpi.data.database.ProfileRows,
    private val authority: PauseIntentAuthority,
) {
    var replacedSelectorChoices: List<String> = emptyList()
        private set

    fun apply(intent: ProfileMutationIntent) {
        when (intent) {
            is AwgUpsertIntent -> {
                saveAwg(intent)
            }

            is AwgImportIntent -> {
                intent.profiles.forEach(::saveAwg)
            }

            is AwgDeleteIntent -> {
                rows.deleteAwg(intent)
            }

            is RelayUpsertIntent -> {
                saveRelay(intent)
            }

            is RelayDeleteIntent -> {
                rows.relayCredentials.clear(intent.profileId)
                rows.relayProfiles.clear(intent.profileId)
                rows.removeImportedGroup(intent.profileId)
            }

            is RelayRenameIntent -> {
                rows.renameRelay(intent)
            }

            is WarpUpsertIntent -> {
                saveWarp(intent)
            }

            is WarpDeleteIntent -> {
                rows.deleteWarp(intent)
            }

            is WarpDeactivateIntent -> {
                deactivateWarp(intent)
            }

            is PrivateBackupReplaceIntent -> {
                replacePrivate(intent)
            }

            is XrayProviderSelectIntent -> {
                rows.selectXray(intent)
            }

            is MeasuredUtilitySelectionIntent -> {
                apply(intent.afterImage)
            }

            is StandaloneAwgSelectIntent -> {
                rows.selectStandaloneAwg(intent)
            }

            is StandaloneAwgCompensateIntent -> {
                compensateStandaloneAwg(intent)
            }

            is StandaloneAwgClearIntent -> {
                clearStandaloneAwg(intent)
            }

            is SelectorSelectIntent -> {
                rows.selectSelector(intent)
            }

            is SubscriptionRefreshIntent -> {
                refreshSubscriptions(intent)
            }

            is SwitchRevertIntent -> {
                revertSwitch(intent)
            }
        }
    }

    private fun deactivateWarp(intent: WarpDeactivateIntent) {
        if (rows.warpProfiles.activeProfileId() == intent.profileId ||
            rows.settings.snapshot().warpProfileId == intent.profileId
        ) {
            rows.clearWarp()
        }
    }

    /**
     * Each row goes back only while it still holds the switch's value, so a newer write (a settings edit, a refresh
     * fallback) survives. A previous member that a refresh removed is never restored.
     */
    private fun revertSwitch(intent: SwitchRevertIntent) {
        if (!matchesOwner(intent.authority, intent.commandId)) return
        val before = intent.before
        val switched = intent.switched
        val now = rows.switchImage(intent.groupId)

        fun <T> restored(
            current: T,
            switchedValue: T,
            beforeValue: T,
        ) = if (current == switchedValue) beforeValue else current
        rows.settings.replace(
            mergeChangedSettingsFields(switched.settings(), before.settings(), rows.settings.snapshot()),
        )
        rows.selection.setAwg(restored(now.awgProfileId, switched.awgProfileId, before.awgProfileId))
        rows.selection.setXray(restored(now.provider, switched.provider, before.provider))
        rows.selection.setActiveGroup(restored(now.activeGroupId, switched.activeGroupId, before.activeGroupId))
        rows.warpProfiles.setActiveProfileId(restored(now.warpProfileId, switched.warpProfileId, before.warpProfileId))
        val groupId = intent.groupId ?: return
        val previous = before.choiceProfileId
        val members =
            rows.groups
                .list()
                .singleOrNull { it.id == groupId }
                ?.members
                .orEmpty()
        val choiceUnchanged =
            now.choiceProfileId == switched.choiceProfileId && now.choiceManual == switched.choiceManual
        if (choiceUnchanged && (previous == null || members.any { it.id == previous })) {
            rows.selection.setChoice(groupId, previous, before.choiceManual)
        }
    }

    private fun refreshSubscriptions(intent: SubscriptionRefreshIntent) {
        rows.groups.list()
        intent.awgProfiles.forEach(::saveAwg)
        intent.removedAwgIds
            .filter { it != rows.selection.awg() }
            .forEach { rows.deleteAwg(AwgDeleteIntent(it)) }
        rows.groups.replace(intent.groups)
        replacedSelectorChoices =
            intent.groups.mapNotNull { group ->
                group.id.takeIf { group.subscription != null && rows.selection.replaceUnavailableChoice(group) }
            }
    }

    private fun compensateStandaloneAwg(intent: StandaloneAwgCompensateIntent) {
        if (matchesOwner(intent.authority, intent.commandId) &&
            rows.selection.awg() == intent.expectedProfileId
        ) {
            rows.warpProfiles.setActiveProfileId(intent.before.warpProfileId)
            rows.settings.update { setWarpEnabled(intent.before.warpEnabled) }
            rows.selection.setAwg(intent.before.awgProfileId)
            rows.selection.setXray(intent.before.provider)
            rows.selection.setActiveGroup(intent.before.selectorGroupId)
        }
    }

    private fun clearStandaloneAwg(intent: StandaloneAwgClearIntent) {
        if (matchesOwner(intent.authority, intent.commandId) &&
            rows.selection.awg() == intent.expectedProfileId
        ) {
            rows.selection.setAwg(null)
        }
    }

    fun applyOwned(
        intent: ProfileMutationIntent,
        receipt: ProfileActivationReceipt,
    ) {
        if (!authority.isCurrent(receipt)) return
        apply(intent)
        if (intent is WarpUpsertIntent) {
            rows.selection.setActiveGroup(null)
            rows.selection.setAwg(null)
            rows.selection.setXray(XrayProviderSelectionRecord())
        }
    }

    fun applyMeasured(
        intent: MeasuredUtilitySelectionIntent,
        receipt: ProfileActivationReceipt,
    ) {
        if (authority.isCurrent(receipt)) apply(intent.afterImage)
    }

    fun applyMeasuredReconstructed(intent: MeasuredUtilitySelectionIntent) {
        if (authority.snapshotAuthority().command?.origin is RuntimeCommandOrigin.MeasuredActivation &&
            matchesOwner(intent.reservation.authority, intent.reservation.commandId)
        ) {
            apply(intent.afterImage)
        }
    }

    fun applyReconstructed(
        intent: ProfileMutationIntent,
        receipt: ProfileActivationReceipt,
    ) = applyOwned(intent, receipt)

    private fun matchesOwner(
        reference: PauseAuthorityRef,
        commandId: String,
    ) = authority.reference() == reference && authority.snapshotAuthority().command?.commandId == commandId

    private fun saveAwg(intent: AwgUpsertIntent) {
        rows.awgCredentials.save(intent.id, intent.secrets)
        rows.awgProfiles.upsertProfile(intent.toEntity())
    }

    private fun saveRelay(intent: RelayUpsertIntent) {
        intent.importedGroup?.let { rows.addImportedGroup(it, intent.profile.id) }
        rows.relayProfiles.save(intent.profile)
        rows.relayCredentials.save(intent.credentials)
        if (intent.clearSelectorOwnership) rows.selection.setActiveGroup(null)
        intent.xraySelectionAfterImage?.let(rows.selection::setXray)
        if (intent.settingsAfterImageBase64 != null) {
            val after = AppSettings.parseFrom(Base64.getDecoder().decode(intent.settingsAfterImageBase64))
            val base = intent.settingsBaseImageBase64?.let { AppSettings.parseFrom(Base64.getDecoder().decode(it)) }
            rows.settings.replace(
                if (base ==
                    null
                ) {
                    after
                } else {
                    mergeChangedSettingsFields(base, after, rows.settings.snapshot())
                },
            )
        } else if (intent.select || intent.modeAfterImage != null) {
            rows.settings.update {
                if (intent.select) applyRelayAfterImage(intent.profile, intent.enabled)
                intent.modeAfterImage?.let(::setRipdpiMode)
            }
        }
    }

    private fun saveWarp(intent: WarpUpsertIntent) {
        rows.warpProfiles.save(intent.profile)
        rows.warpCredentials.save(intent.profile.id, intent.credentials)
        rows.warpEndpoints.clearProfile(intent.profile.id)
        intent.endpoints.forEach(rows.warpEndpoints::save)
        if (intent.activate) {
            rows.warpProfiles.setActiveProfileId(intent.profile.id)
            rows.settings.update { applyWarpAfterImage(intent.profile, intent.scannerMode) }
        } else if (rows.warpProfiles.activeProfileId() == intent.profile.id) {
            val settings = rows.settings.snapshot()
            val accountKind = normalizeWarpAccountKind(intent.profile.accountKind)
            if (settings.warpProfileId == intent.profile.id && settings.warpAccountKind != accountKind) {
                // Reconcile metadata in this transaction without restoring a cleared provider selection.
                rows.settings.update { setWarpAccountKind(accountKind) }
            }
        }
    }

    private fun replacePrivate(intent: PrivateBackupReplaceIntent) {
        val data = intent.data
        rows.selection.setAwg(null)
        rows.warpProfiles.setActiveProfileId(null)
        rows.selection.setXray(XrayProviderSelectionRecord())
        rows.relayCredentials.clearAll()
        rows.relayProfiles.clearAll()
        data.relayCredentials.forEach(rows.relayCredentials::save)
        data.relayProfiles.forEach(rows.relayProfiles::save)
        rows.warpEndpoints.clearAll()
        rows.warpCredentials.clearAll()
        rows.warpProfiles.clearAll()
        data.warpCredentials.forEach { rows.warpCredentials.save(it.profileId, it) }
        data.warpProfiles.forEach(rows.warpProfiles::save)
        rows.warpProfiles.setActiveProfileId(data.warpActiveProfileId)
        rows.awgCredentials.clearAll()
        rows.awgProfiles.deleteAll()
        data.awgProfiles.forEach {
            it.secrets?.let { secrets -> rows.awgCredentials.save(it.id, secrets) }
            rows.awgProfiles.upsertProfile(it.toEntity())
        }
        rows.xraySecrets.clearAll()
        rows.xrayMetadata.clearAll()
        data.xraySecrets.forEach(rows.xraySecrets::save)
        data.xrayMetadata.forEach(rows.xrayMetadata::save)
        rows.selection.setXray(data.xraySelection)
        rows.selection.setAwg(intent.activeAwgProfileId?.takeIf { id -> data.awgProfiles.any { it.id == id } })
    }
}

internal const val ProfileMutationIntentSchemaVersion = 2

@Serializable
internal sealed interface ProfileMutationIntent {
    val family: ProfileMutationFamily
}

@Serializable
@SerialName("awg_upsert")
internal data class AwgUpsertIntent(
    val id: String,
    val name: String,
    val requestJson: String,
    val updatedAt: Long,
    val secrets: AwgSecrets,
) : ProfileMutationIntent {
    override val family: ProfileMutationFamily = ProfileMutationFamily.Awg

    fun toEntity() = AwgProfileEntity(id = id, name = name, requestJson = requestJson, updatedAt = updatedAt)
}

@Serializable
@SerialName("awg_delete")
internal data class AwgDeleteIntent(
    val profileId: String,
) : ProfileMutationIntent {
    override val family: ProfileMutationFamily = ProfileMutationFamily.Awg
}

@Serializable
@SerialName("relay_upsert")
internal data class RelayUpsertIntent(
    val profile: RelayProfileRecord,
    val credentials: RelayCredentialRecord,
    val enabled: Boolean,
    val select: Boolean,
    val settingsAfterImageBase64: String? = null,
    /** Snapshot the after-image was built from; when present, replay merges instead of overwriting. */
    val settingsBaseImageBase64: String? = null,
    val modeAfterImage: String? = null,
    val xraySelectionAfterImage: XrayProviderSelectionRecord? = null,
    val clearSelectorOwnership: Boolean = false,
    val importedGroup: ProxyGroup? = null,
) : ProfileMutationIntent {
    override val family: ProfileMutationFamily = ProfileMutationFamily.Relay
}

@Serializable
@SerialName("relay_delete")
internal data class RelayDeleteIntent(
    val profileId: String,
) : ProfileMutationIntent {
    override val family: ProfileMutationFamily = ProfileMutationFamily.Relay
}

@Serializable
@SerialName("relay_rename")
internal data class RelayRenameIntent(
    val profileId: String,
    val newProfileId: String,
) : ProfileMutationIntent {
    override val family: ProfileMutationFamily = ProfileMutationFamily.Relay
}

@Serializable
@SerialName("xray_provider_select")
internal data class XrayProviderSelectIntent(
    val records: XrayProfileRecordPair? = null,
    val selection: XrayProviderSelectionRecord,
    val modeAfterImage: String,
) : ProfileMutationIntent {
    override val family: ProfileMutationFamily = ProfileMutationFamily.Xray
}

@Serializable
@SerialName("private_backup_replace")
internal data class PrivateBackupReplaceIntent(
    val data: BackupPrivateDataV1,
    val activeAwgProfileId: String? = null,
) : ProfileMutationIntent {
    override val family: ProfileMutationFamily = ProfileMutationFamily.Backup
}

@Serializable
@SerialName("warp_upsert")
internal data class WarpUpsertIntent(
    val profile: WarpProfile,
    val credentials: WarpCredentials,
    val endpoints: List<WarpEndpointCacheEntry>,
    val activate: Boolean,
    val scannerMode: String,
) : ProfileMutationIntent {
    override val family: ProfileMutationFamily = ProfileMutationFamily.Warp
}

@Serializable
@SerialName("warp_delete")
internal data class WarpDeleteIntent(
    val profileId: String,
    val clearActive: Boolean,
) : ProfileMutationIntent {
    override val family: ProfileMutationFamily = ProfileMutationFamily.Warp
}

@Serializable
@SerialName("warp_deactivate")
internal data class WarpDeactivateIntent(
    val profileId: String,
) : ProfileMutationIntent {
    override val family: ProfileMutationFamily = ProfileMutationFamily.Warp
}

private fun AppSettings.Builder.applyWarpAfterImage(
    profile: WarpProfile,
    scannerMode: String,
) {
    setWarpProfileId(profile.id)
    setWarpAccountKind(normalizeWarpAccountKind(profile.accountKind))
    setWarpZeroTrustOrg(profile.zeroTrustOrg)
    setWarpSetupState(normalizeWarpSetupState(profile.setupState))
    setWarpLastScannerMode(normalizeWarpScannerMode(scannerMode))
}

private fun AppSettings.Builder.clearWarpAfterImage() {
    setWarpProfileId(DefaultWarpProfileId)
    setWarpAccountKind(WarpAccountKindConsumerFree)
    setWarpZeroTrustOrg("")
    setWarpSetupState(WarpSetupStateNotConfigured)
    setWarpLastScannerMode(WarpScannerModeAutomatic)
}

/** Contains only the original command identity; transient network proof is never serialized. */
@Serializable
internal data class MeasuredActivationReservation(
    val authority: PauseAuthorityRef,
    val commandId: String,
    val mode: String,
) {
    init {
        require(commandId.isNotBlank() && Mode.fromString(mode).preferenceValue == mode)
    }
}

@Serializable
@SerialName("measured_utility_selection")
internal data class MeasuredUtilitySelectionIntent(
    val reservation: MeasuredActivationReservation,
    val afterImage: ProfileMutationIntent,
) : ProfileMutationIntent {
    override val family: ProfileMutationFamily get() = afterImage.family

    init {
        require(
            afterImage is RelayUpsertIntent || afterImage is XrayProviderSelectIntent ||
                afterImage is SelectorSelectIntent,
        )
    }
}

@Serializable
@SerialName("selector_select")
internal data class SelectorSelectIntent(
    val groupId: String,
    val memberId: String,
    val mode: String,
) : ProfileMutationIntent {
    override val family = ProfileMutationFamily.Relay
}

@Serializable
@SerialName("standalone_awg_select")
internal data class StandaloneAwgSelectIntent(
    val profileId: String,
) : ProfileMutationIntent {
    override val family = ProfileMutationFamily.Awg
}

@Serializable
internal data class StandaloneSelectionBeforeImage(
    val awgProfileId: String?,
    val provider: XrayProviderSelectionRecord,
    val selectorGroupId: String?,
    val warpProfileId: String?,
    val warpEnabled: Boolean,
)

@Serializable
@SerialName("standalone_awg_compensate")
internal data class StandaloneAwgCompensateIntent(
    val authority: PauseAuthorityRef,
    val commandId: String,
    val expectedProfileId: String,
    val before: StandaloneSelectionBeforeImage,
) : ProfileMutationIntent {
    override val family = ProfileMutationFamily.Awg
}

/** The rows an explicit switch overwrites: settings, provider pointers, and the switched group's choice. */
@Serializable
internal data class SwitchRowsImage(
    val settingsBase64: String,
    val awgProfileId: String?,
    val provider: XrayProviderSelectionRecord,
    val activeGroupId: String?,
    val warpProfileId: String?,
    val choiceProfileId: String?,
    val choiceManual: Boolean,
) {
    fun settings(): AppSettings = AppSettings.parseFrom(Base64.getDecoder().decode(settingsBase64))
}

internal fun com.poyka.ripdpi.data.database.ProfileRows.switchImage(groupId: String?): SwitchRowsImage {
    val choice = groupId?.let(selection::choice)
    return SwitchRowsImage(
        Base64.getEncoder().encodeToString(settings.snapshot().toByteArray()),
        selection.awg(),
        selection.xray(),
        selection.activeGroup(),
        warpProfiles.activeProfileId(),
        choice?.profileId,
        choice?.isManual == true,
    )
}

/** Captures the rows around [apply], in the switch's own transaction, so a rejected switch can put them back. */
internal fun com.poyka.ripdpi.data.database.ProfileRows.captureSwitch(
    receipt: ProfileActivationReceipt,
    groupId: String?,
    apply: () -> Unit,
): SwitchRevertIntent {
    val before = switchImage(groupId)
    apply()
    return SwitchRevertIntent(receipt.authority, receipt.commandId, groupId, before, switchImage(groupId))
}

@Serializable
@SerialName("switch_revert")
internal data class SwitchRevertIntent(
    val authority: PauseAuthorityRef,
    val commandId: String,
    val groupId: String?,
    val before: SwitchRowsImage,
    val switched: SwitchRowsImage,
) : ProfileMutationIntent {
    override val family = ProfileMutationFamily.Relay
}

@Serializable
@SerialName("standalone_awg_clear")
internal data class StandaloneAwgClearIntent(
    val authority: PauseAuthorityRef,
    val commandId: String,
    val expectedProfileId: String,
) : ProfileMutationIntent {
    override val family = ProfileMutationFamily.Awg
}

private fun com.poyka.ripdpi.data.database.ProfileRows.renameRelay(intent: RelayRenameIntent) {
    val profile = relayProfiles.load(intent.profileId) ?: return
    relayCredentials.load(intent.profileId)?.let {
        relayCredentials.save(it.copy(profileId = intent.newProfileId))
    }
    relayProfiles.save(profile.copy(id = intent.newProfileId))
    relayCredentials.clear(intent.profileId)
    relayProfiles.clear(intent.profileId)
    if (settings.snapshot().relayProfileId == intent.profileId) {
        settings.update { relayProfileId = intent.newProfileId }
    }
}

private fun com.poyka.ripdpi.data.database.ProfileRows.selectXray(intent: XrayProviderSelectIntent) {
    intent.records?.let {
        xrayMetadata.save(it.metadata)
        xraySecrets.save(it.secret)
    }
    selection.setActiveGroup(null)
    selection.setXray(intent.selection)
    settings.update { setRipdpiMode(intent.modeAfterImage) }
}

private fun com.poyka.ripdpi.data.database.ProfileRows.selectStandaloneAwg(intent: StandaloneAwgSelectIntent) {
    warpProfiles.setActiveProfileId(null)
    settings.update { setWarpEnabled(false) }
    selection.setActiveGroup(null)
    selection.setAwg(intent.profileId)
    selection.setXray(XrayProviderSelectionRecord())
}

private fun com.poyka.ripdpi.data.database.ProfileRows.selectSelector(intent: SelectorSelectIntent) {
    warpProfiles.setActiveProfileId(null)
    settings.update {
        setRipdpiMode(intent.mode)
        setWarpEnabled(false)
    }
    selection.setXray(XrayProviderSelectionRecord())
    selection.setAwg(null)
    selection.setChoice(intent.groupId, intent.memberId, true)
    selection.setActiveGroup(intent.groupId)
}

private fun com.poyka.ripdpi.data.database.ProfileRows.clearWarp() {
    warpProfiles.setActiveProfileId(null)
    settings.update { clearWarpAfterImage() }
}

private fun com.poyka.ripdpi.data.database.ProfileRows.deleteAwg(intent: AwgDeleteIntent) {
    if (selection.awg() == intent.profileId) selection.setAwg(null)
    awgCredentials.clear(intent.profileId)
    awgProfiles.getProfile(intent.profileId)?.let(awgProfiles::deleteProfile)
}

private fun com.poyka.ripdpi.data.database.ProfileRows.deleteWarp(intent: WarpDeleteIntent) {
    if (intent.clearActive) clearWarp()
    warpEndpoints.clearProfile(intent.profileId)
    warpCredentials.clear(intent.profileId)
    warpProfiles.remove(intent.profileId)
}
