package com.poyka.ripdpi.data.store.backup

import com.poyka.ripdpi.data.backup.AwgBackupProfile
import com.poyka.ripdpi.data.backup.BackupPrivateDataV1
import com.poyka.ripdpi.data.backup.validateBackupPrivateData
import com.poyka.ripdpi.data.database.ProfileDatabase
import com.poyka.ripdpi.data.database.ProfileRows
import com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator
import com.poyka.ripdpi.data.persistence.AwgCredentialRows
import com.poyka.ripdpi.data.persistence.WarpProfileRows
import com.poyka.ripdpi.data.persistence.XrayMetadataRows
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

/** Snapshot/replace boundary for FULL-only profile families stored outside proxy groups. */
interface BackupPrivateDataStore {
    suspend fun snapshot(): BackupPrivateDataV1

    suspend fun replaceAll(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        data: BackupPrivateDataV1,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome
}

/** Private profile backup reads and replacements use the shared Room transaction boundary. */
@Singleton
class DefaultBackupPrivateDataStore
    @Inject
    internal constructor(
        private val database: ProfileDatabase,
        private val profileMutations: ProfileMutationCoordinator,
    ) : BackupPrivateDataStore {
        override suspend fun snapshot(): BackupPrivateDataV1 = database.read { it.privateBackupSnapshot() }

        override suspend fun replaceAll(
            preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
            data: BackupPrivateDataV1,
        ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome {
            data.validateBackupPrivateData()
            return profileMutations.replacePrivateBackup(preparation, data)
        }
    }

internal fun ProfileRows.privateBackupSnapshot(): BackupPrivateDataV1 {
    val relayProfileSnapshot = relayProfiles.list()
    val warpProfileSnapshot = warpProfiles.loadAll()
    require(warpProfileSnapshot.size == records.keys(WarpProfileRows.Namespace).size)
    val xraySnapshot = xrayMetadata.list()
    require(xraySnapshot.size == records.keys(XrayMetadataRows.Namespace).size)
    val awgCredentialIds = records.keys(AwgCredentialRows.Namespace)
    return BackupPrivateDataV1(
        relayProfiles = relayProfileSnapshot,
        relayCredentials = relayProfileSnapshot.mapNotNull { relayCredentials.load(it.id) },
        warpProfiles = warpProfileSnapshot,
        warpCredentials = warpProfileSnapshot.mapNotNull { warpCredentials.load(it.id) },
        warpActiveProfileId = warpProfiles.activeProfileId(),
        awgProfiles =
            awgProfiles.allProfiles().map { profile ->
                AwgBackupProfile(
                    id = profile.id,
                    name = profile.name,
                    requestJson = profile.requestJson,
                    updatedAt = profile.updatedAt,
                    secrets =
                        profile.id.takeIf { it in awgCredentialIds }?.let {
                            requireNotNull(awgCredentials.load(it))
                        },
                )
            },
        xrayMetadata = xraySnapshot,
        xraySecrets = xraySnapshot.map { requireNotNull(xraySecrets.load(it.profileId)) },
        xraySelection = selection.xray(),
    ).also { it.validateBackupPrivateData() }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BackupPrivateDataStoreModule {
    @Binds
    @Singleton
    abstract fun bindBackupPrivateDataStore(store: DefaultBackupPrivateDataStore): BackupPrivateDataStore
}
