package com.poyka.ripdpi.data.mutation

import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.backup.BackupPrivateDataV1
import com.poyka.ripdpi.data.backup.validateBackupPrivateData
import com.poyka.ripdpi.data.profile.ProfileMutationPreparation
import com.poyka.ripdpi.data.profile.selector.SelectorChoiceOrigin
import com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome
import com.poyka.ripdpi.data.withNewOwnershipGeneration
import com.poyka.ripdpi.proto.AppSettings
import kotlinx.coroutines.sync.withLock

interface ProfileBackupMutationCoordinator {
    suspend fun restoreBackup(
        preparation: ProfileMutationPreparation,
        groups: List<ProxyGroup>?,
        rules: List<com.poyka.ripdpi.data.rules.RuleEntity>?,
        settings: AppSettings?,
        privateData: BackupPrivateDataV1?,
    ): ProfileMutationOutcome

    suspend fun replacePrivateBackup(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        data: BackupPrivateDataV1,
    ): ProfileMutationOutcome
}

/** Commits a backup replacement with its profile ownership and settings in one transaction. */
internal class ProfileBackupMutations(
    private val runtime: ProfileMutationRuntime,
) : ProfileBackupMutationCoordinator {
    override suspend fun replacePrivateBackup(
        preparation: ProfileMutationPreparation,
        data: BackupPrivateDataV1,
    ): ProfileMutationOutcome {
        data.validateBackupPrivateData()
        return runtime.afterImageWriter.execute(preparation, PrivateBackupReplaceIntent(data, null))
    }

    override suspend fun restoreBackup(
        preparation: ProfileMutationPreparation,
        groups: List<ProxyGroup>?,
        rules: List<com.poyka.ripdpi.data.rules.RuleEntity>?,
        settings: AppSettings?,
        privateData: BackupPrivateDataV1?,
    ): ProfileMutationOutcome =
        runtime.mutex.withLock {
            privateData?.validateBackupPrivateData()
            runtime.recover()
            runtime.catalog.invalidate()
            val changedChoices = mutableSetOf<String>()
            runtime.database.withAuthority(
                runtime.pauseAuthority,
                afterCommit = {
                    changedChoices.forEach { id ->
                        runtime.activeGroup.publishCommittedChoice(id, SelectorChoiceOrigin.Reconstruction)
                    }
                    runtime.warpRevisions.invalidateAll()
                    runtime.mutationGeneration.completed()
                },
            ) { rows ->
                val result =
                    runtime.pauseAuthority.invalidateForMutation(
                        preparation.origin,
                        java.util.UUID
                            .randomUUID()
                            .toString(),
                        preparation.expectedPauseAuthority,
                    )
                check(result != ProfileMutationOutcome.Superseded) { "Profile restore was superseded" }
                privateData?.let {
                    ProfileMutationRowWriter(
                        rows,
                        runtime.pauseAuthority,
                    ).apply(PrivateBackupReplaceIntent(it, null))
                }
                groups?.let {
                    val active = rows.selection.activeGroup()
                    rows.groups.replace(it.map(ProxyGroup::withNewOwnershipGeneration))
                    changedChoices += rows.selection.reconcileRestoredGroups(it)
                    if (active != null && rows.selection.activeGroup() == null) changedChoices += active
                }
                rules?.let {
                    rows.rules.clear()
                    rows.rules.insert(it)
                }
                settings?.let { restored ->
                    val device = rows.settings.snapshot()
                    rows.settings.replace(
                        restored
                            .toBuilder()
                            .setBiometricEnabled(device.biometricEnabled)
                            .setBackupPin(device.backupPin)
                            .setAppLockResetNoticePending(device.appLockResetNoticePending)
                            .build(),
                    )
                }
                result
            }
        }
}
