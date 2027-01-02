package com.poyka.ripdpi.data.store.backup

import android.util.Log
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.data.SecretString
import com.poyka.ripdpi.data.backup.BackupImporter
import com.poyka.ripdpi.data.backup.BackupPrivateDataV1
import com.poyka.ripdpi.data.backup.BackupRestoreDecoder
import com.poyka.ripdpi.data.backup.BackupSettingsConverter
import com.poyka.ripdpi.data.backup.BackupV1
import com.poyka.ripdpi.data.backup.ProfileDecodeResult
import com.poyka.ripdpi.data.backup.UnsupportedBackupVersion
import com.poyka.ripdpi.data.backup.validateBackupPrivateData
import com.poyka.ripdpi.data.rules.OutboundTag
import com.poyka.ripdpi.data.rules.RuleEntity
import com.poyka.ripdpi.data.subscription.singbox.PackageRoutingAction
import com.poyka.ripdpi.proto.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import javax.inject.Inject

private const val LogTag = "BackupRestore"

private sealed interface BackupImportOutcome {
    data class Ready(
        val document: BackupV1,
    ) : BackupImportOutcome

    data class Unsupported(
        val found: Int,
        val supported: Int,
    ) : BackupImportOutcome

    data class Malformed(
        val reason: String,
    ) : BackupImportOutcome
}

private sealed interface StagedRestoreOutcome {
    data class Ready(
        val staged: StagedRestore,
    ) : StagedRestoreOutcome

    data class Aborted(
        val reason: String,
    ) : StagedRestoreOutcome
}

/**
 * Which categories of a backup the user opted to restore. Unchecked categories
 * are left untouched in the live stores.
 */
data class RestoreSelection(
    val profilesAndGroups: Boolean,
    val routes: Boolean,
    val settings: Boolean,
) {
    /** `true` when at least one category is selected. */
    val any: Boolean get() = profilesAndGroups || routes || settings
}

/**
 * Read-only summary of a parsed backup, computed BEFORE any write. Drives the
 * preview screen (per-category counts + schema version + restorability).
 */
data class BackupPreview(
    val schemaVersion: Int,
    val appVersion: String,
    val createdAtEpochMillis: Long,
    val containsCredentials: Boolean,
    /** Profiles that decoded cleanly and can be restored. */
    val restorableProfileCount: Int,
    /** Groups present in the backup. */
    val groupCount: Int,
    /** Routing rules present in the backup. */
    val ruleCount: Int,
    /** Number of settings keys present in the backup `settings` map. */
    val settingCount: Int,
    /**
     * Display names of profiles that could NOT be decoded (typically a SHARE
     * backup whose redacted credentials were stripped). Surfaced honestly so the
     * user understands why a SHARE backup cannot restore profiles.
     */
    val undecodableProfiles: List<String>,
    val securityEffects: BackupSecurityEffects = BackupSecurityEffects(),
    val bypassRuleCount: Int = 0,
    val groupBypassRuleCount: Int = 0,
    val commandLineForReachability: SecretString? = null,
    val commandLineMode: String? = null,
    val commandLineConflictsWithStrategy: Boolean = false,
    /** `true` when the profiles+groups category has anything worth restoring. */
    val canRestoreProfilesAndGroups: Boolean = restorableProfileCount > 0 || groupCount > 0,
) {
    /** `true` when no profile could be decoded but the backup claims to carry some. */
    val hasUndecodableProfiles: Boolean get() = undecodableProfiles.isNotEmpty()
}

/** Result of parsing a backup string into a [BackupPreview]. */
sealed interface BackupPreviewResult {
    data class Ready(
        val preview: BackupPreview,
    ) : BackupPreviewResult

    /** Schema version is newer than this app supports; restore is refused outright. */
    data class UnsupportedVersion(
        val found: Int,
        val supported: Int,
    ) : BackupPreviewResult

    /** The JSON was malformed or did not parse into a backup document. */
    data class Malformed(
        val reason: String,
    ) : BackupPreviewResult
}

/** Result of applying a restore. */
sealed interface RestoreResult {
    /** The restore committed. [restartRequired] is always `true` for a successful restore. */
    data class Success(
        val restartRequired: Boolean = true,
    ) : RestoreResult

    /** Nothing was selected, so no write occurred. */
    data object NothingSelected : RestoreResult

    /** Schema version is newer than this app supports; live data was NOT touched. */
    data class UnsupportedVersion(
        val found: Int,
        val supported: Int,
    ) : RestoreResult

    /** Parsing, staging or transaction commit failed; the previous data remains intact. */
    data class Aborted(
        val reason: String,
    ) : RestoreResult
}

/**
 * Validated, in-memory staging of everything a restore will write. Building this
 * fully (and validating it) before any live store is touched is the "staging area"
 * required by the task: if staging throws, the live data is never modified.
 */
private data class StagedRestore(
    val groups: List<ProxyGroup>?,
    val privateData: BackupPrivateDataV1?,
    val rules: List<RuleEntity>?,
    val settings: AppSettings?,
)

/**
 * Parses a backup document and applies a selective, staged, atomic restore into the
 * shared Room database.
 *
 * Contract honored:
 * - **Preview before write** — [preview] decodes counts and decode failures with no
 *   side effects.
 * - **Strict version gating** — a newer-than-app schema is refused and NEVER
 *   partially overwrites; older versions migrate (via [BackupImporter.import]).
 * - **Staging + integrity** — [restore] decodes and validates the whole selected
 *   payload into [StagedRestore] first; only then does it commit. Malformed JSON or
 *   a decode failure aborts without touching live data.
 * - **Atomic commit** — all selected categories commit in one database transaction.
 *   A failure or cancellation before commit rolls the transaction back. Cancellation
 *   after commit does not undo saved data. Restore requires a process restart.
 * - **SHARE backups** — servers and subscription links are stripped, so the
 *   profiles+groups category is never staged and the live servers stay in place.
 */
class BackupRestoreUseCase
    @Inject
    constructor(
        private val profileMutations: com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator,
    ) {
        /** Parses [json] into a [BackupPreview] without touching any store. */
        fun preview(json: String): BackupPreviewResult =
            when (val imported = importBackup(json, "Backup preview parse failed")) {
                is BackupImportOutcome.Ready -> {
                    imported.document.toPreviewResult()
                }

                is BackupImportOutcome.Unsupported -> {
                    BackupPreviewResult.UnsupportedVersion(found = imported.found, supported = imported.supported)
                }

                is BackupImportOutcome.Malformed -> {
                    BackupPreviewResult.Malformed(reason = imported.reason)
                }
            }

        private fun previewSettings(settings: Map<String, String>): AppSettings? =
            try {
                BackupSettingsConverter.fromMap(settings)
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: IllegalStateException) {
                null
            }

        private fun BackupV1.toPreviewResult(): BackupPreviewResult {
            val decoded = BackupRestoreDecoder.decodeProfiles(this)
            val restorable = decoded.filterIsInstance<ProfileDecodeResult.Decoded>()
            val failed = decoded.filterIsInstance<ProfileDecodeResult.Failed>()
            val redacted = hasOnlyRedactedServers()
            val restorableProfileIds =
                buildSet {
                    if (redacted) return@buildSet
                    groups.forEach { group -> group.members.forEach { add(it.id) } }
                    restorable.forEach { add(it.profile.id) }
                }
            val separateProfileCount =
                privateData?.let {
                    it.relayProfiles.size + it.warpProfiles.size + it.awgProfiles.size + it.xrayMetadata.size
                } ?: 0

            val restorableCount = restorableProfileIds.size + separateProfileCount
            val restoredSettings = previewSettings(settings)
            val commandSettings = restoredSettings?.takeIf { it.enableCmdSettings }
            return BackupPreviewResult.Ready(
                BackupPreview(
                    schemaVersion = schemaVersion,
                    appVersion = appVersion,
                    createdAtEpochMillis = createdAtEpochMillis,
                    containsCredentials = containsCredentials,
                    restorableProfileCount = restorableCount,
                    groupCount = groups.size,
                    ruleCount = rules.size,
                    settingCount = settings.size,
                    undecodableProfiles =
                        if (redacted) {
                            decoded.map { result ->
                                when (result) {
                                    is ProfileDecodeResult.Decoded -> result.profile.displayName
                                    is ProfileDecodeResult.Failed -> result.displayName
                                }
                            }
                        } else {
                            failed.map { it.displayName }
                        },
                    securityEffects = restoredSettings?.backupSecurityEffects() ?: BackupSecurityEffects(),
                    bypassRuleCount =
                        rules.map(BackupRestoreDecoder::ruleExportToEntity).count {
                            it.enabled && it.outboundTag == OutboundTag.Bypass
                        },
                    groupBypassRuleCount =
                        groups.sumOf { group ->
                            group.packageRoutingRules.count { it.action == PackageRoutingAction.BYPASS }
                        },
                    commandLineForReachability = commandSettings?.let { SecretString(it.cmdArgs) },
                    commandLineMode = commandSettings?.ripdpiMode,
                    commandLineConflictsWithStrategy = !commandSettings?.strategyChainYaml.isNullOrBlank(),
                    canRestoreProfilesAndGroups = !redacted && (restorableCount > 0 || groups.isNotEmpty()),
                ),
            )
        }

        /**
         * Applies a restore of the categories selected in [selection].
         *
         * Decoding + staging happens entirely before any live write, so any failure
         * leaves the live stores untouched. On success, the caller is expected to
         * restart the process so runtime consumers reinitialize.
         */
        suspend fun restore(
            json: String,
            selection: RestoreSelection,
        ): RestoreResult =
            when {
                !selection.any -> {
                    RestoreResult.NothingSelected
                }

                else -> {
                    when (val imported = importBackup(json, "Backup restore parse failed")) {
                        is BackupImportOutcome.Ready -> {
                            restoreImported(imported.document, selection)
                        }

                        is BackupImportOutcome.Unsupported -> {
                            RestoreResult.UnsupportedVersion(found = imported.found, supported = imported.supported)
                        }

                        is BackupImportOutcome.Malformed -> {
                            RestoreResult.Aborted(reason = imported.reason)
                        }
                    }
                }
            }

        private suspend fun restoreImported(
            document: BackupV1,
            selection: RestoreSelection,
        ): RestoreResult =
            when (val outcome = stageSafely(document, selection)) {
                is StagedRestoreOutcome.Ready -> commit(outcome.staged, selection)
                is StagedRestoreOutcome.Aborted -> RestoreResult.Aborted(reason = outcome.reason)
            }

        @Suppress("TooGenericExceptionCaught")
        private suspend fun commit(
            staged: StagedRestore,
            selection: RestoreSelection,
        ): RestoreResult {
            val hasProfileChanges = staged.groups != null || staged.privateData != null
            if (!hasProfileChanges && staged.rules == null && staged.settings == null) {
                return RestoreResult.Success()
            }
            return try {
                val preparation =
                    profileMutations.captureMutation(
                        com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.RestoreProfiles,
                    )
                val outcome =
                    profileMutations.restoreBackup(
                        preparation,
                        staged.groups,
                        staged.rules,
                        staged.settings,
                        staged.privateData,
                    )
                check(
                    outcome != com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome.Superseded,
                ) { "Profile restore intent was superseded" }
                Log.i(
                    LogTag,
                    "Backup restore committed: profiles+groups=${selection.profilesAndGroups} " +
                        "routes=${selection.routes} settings=${staged.settings != null}",
                )
                RestoreResult.Success(restartRequired = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w(LogTag, "Backup restore transaction failed: ${failure::class.simpleName}")
                RestoreResult.Aborted(reason = failure::class.simpleName.orEmpty())
            }
        }

        private suspend fun stageSafely(
            document: BackupV1,
            selection: RestoreSelection,
        ): StagedRestoreOutcome =
            try {
                StagedRestoreOutcome.Ready(stage(document, selection))
            } catch (e: IllegalArgumentException) {
                Log.w(LogTag, "Backup restore staging failed; live data untouched: ${e::class.simpleName}")
                StagedRestoreOutcome.Aborted(reason = e::class.simpleName.orEmpty())
            } catch (e: IllegalStateException) {
                Log.w(LogTag, "Backup restore staging failed; live data untouched: ${e::class.simpleName}")
                StagedRestoreOutcome.Aborted(reason = e::class.simpleName.orEmpty())
            }

        private fun importBackup(
            json: String,
            malformedLogPrefix: String,
        ): BackupImportOutcome =
            try {
                BackupImportOutcome.Ready(BackupImporter.import(json))
            } catch (e: UnsupportedBackupVersion) {
                BackupImportOutcome.Unsupported(found = e.found, supported = e.supported)
            } catch (e: SerializationException) {
                Log.w(LogTag, "$malformedLogPrefix: ${e::class.simpleName}")
                BackupImportOutcome.Malformed(reason = e::class.simpleName.orEmpty())
            } catch (e: IllegalArgumentException) {
                Log.w(LogTag, "$malformedLogPrefix: ${e::class.simpleName}")
                BackupImportOutcome.Malformed(reason = e::class.simpleName.orEmpty())
            } catch (e: IllegalStateException) {
                Log.w(LogTag, "$malformedLogPrefix: ${e::class.simpleName}")
                BackupImportOutcome.Malformed(reason = e::class.simpleName.orEmpty())
            }

        private suspend fun stage(
            document: BackupV1,
            selection: RestoreSelection,
        ): StagedRestore {
            val restoreServers = selection.profilesAndGroups && !document.hasOnlyRedactedServers()
            val groups =
                if (restoreServers) {
                    // Only profiles that decode cleanly are staged; SHARE-stripped
                    // profiles are excluded (already surfaced in the preview).
                    val profiles =
                        BackupRestoreDecoder
                            .decodeProfiles(document)
                            .filterIsInstance<ProfileDecodeResult.Decoded>()
                            .map { it.profile }
                    reconcileProfilesWithGroups(document.groups, profiles)
                } else {
                    null
                }
            val privateData =
                document.privateData.takeIf { restoreServers }?.also {
                    it
                        .validateBackupPrivateData()
                }
            val rules =
                if (selection.routes) {
                    document.rules.map(BackupRestoreDecoder::ruleExportToEntity)
                } else {
                    null
                }
            val settings =
                if (selection.settings) {
                    BackupSettingsConverter.fromMap(document.settings)
                } else {
                    null
                }
            return StagedRestore(groups = groups, privateData = privateData, rules = rules, settings = settings)
        }

        private fun BackupV1.hasOnlyRedactedServers(): Boolean =
            !containsCredentials &&
                groups.all { it.members.isEmpty() } &&
                (profiles.isNotEmpty() || groups.all { it.subscription?.link.isNullOrBlank() })

        private fun reconcileProfilesWithGroups(
            groups: List<ProxyGroup>,
            profiles: List<ProxyProfile>,
        ): List<ProxyGroup> {
            val reconciled = groups.toMutableList()
            val groupIndexes = groups.withIndex().associate { it.value.id to it.index }
            val persistedProfileIds = groups.flatMap { it.members }.mapTo(mutableSetOf()) { it.id }

            profiles.forEach { profile ->
                val groupIndex =
                    requireNotNull(groupIndexes[profile.groupId]) {
                        "Backup profile ${profile.id} references missing group ${profile.groupId}"
                    }
                if (persistedProfileIds.add(profile.id)) {
                    val group = reconciled[groupIndex]
                    reconciled[groupIndex] = group.copy(members = group.members + profile)
                }
            }

            return reconciled
        }
    }
