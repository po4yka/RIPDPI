package com.poyka.ripdpi.data.store.backup

import com.poyka.ripdpi.data.backup.AwgBackupProfile
import com.poyka.ripdpi.data.backup.BackupPrivateDataV1
import com.poyka.ripdpi.data.backup.validateBackupPrivateData
import com.poyka.ripdpi.data.database.ProfileDatabase
import com.poyka.ripdpi.data.database.ProfileRows
import com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator
import com.poyka.ripdpi.data.profile.xray.XrayProfileMetadataRecord
import com.poyka.ripdpi.data.profile.xray.XrayProfileSecretRecord
import com.poyka.ripdpi.data.profile.xray.XrayProviderSelectionRecord
import com.poyka.ripdpi.data.secret.UnreadableCredentialException
import com.poyka.ripdpi.data.secret.logUnreadableCredential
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
    val awgProfileSnapshot = awgProfiles.allProfiles()
    val unreadableXrayIds = mutableSetOf<String>()
    val xrayPairs = mutableListOf<Pair<XrayProfileMetadataRecord, XrayProfileSecretRecord?>>()
    for (metadata in xrayMetadata.list()) {
        try {
            xrayPairs += metadata to xraySecrets.load(metadata.profileId)
        } catch (error: UnreadableCredentialException) {
            logUnreadableCredential(UnreadableBackupAction, error)
            unreadableXrayIds += metadata.profileId
        }
    }
    return BackupPrivateDataV1(
        relayProfiles = relayProfileSnapshot,
        relayCredentials = relayProfileSnapshot.mapNotNull { exportable { relayCredentials.load(it.id) } },
        warpProfiles = warpProfileSnapshot,
        warpCredentials =
            warpCredentials.loadAll().filter { credential ->
                warpProfileSnapshot.any {
                    it.id ==
                        credential.profileId
                }
            },
        warpActiveProfileId = warpProfiles.activeProfileId(),
        awgProfiles =
            awgProfileSnapshot.map { profile ->
                AwgBackupProfile(
                    id = profile.id,
                    name = profile.name,
                    requestJson = profile.requestJson,
                    updatedAt = profile.updatedAt,
                    secrets = exportable { awgCredentials.load(profile.id) },
                )
            },
        xrayMetadata = xrayPairs.map { it.first },
        xraySecrets = xrayPairs.mapNotNull { it.second },
        xraySelection =
            selection.xray().takeUnless { it.activeProfileId in unreadableXrayIds }
                ?: XrayProviderSelectionRecord(),
    ).also { it.validateBackupPrivateData() }
}

private fun <T : Any> exportable(load: () -> T?): T? =
    try {
        load()
    } catch (error: UnreadableCredentialException) {
        logUnreadableCredential(UnreadableBackupAction, error)
        null
    }

private const val UnreadableBackupAction = "left out of a backup"

@Module
@InstallIn(SingletonComponent::class)
abstract class BackupPrivateDataStoreModule {
    @Binds
    @Singleton
    abstract fun bindBackupPrivateDataStore(store: DefaultBackupPrivateDataStore): BackupPrivateDataStore
}
