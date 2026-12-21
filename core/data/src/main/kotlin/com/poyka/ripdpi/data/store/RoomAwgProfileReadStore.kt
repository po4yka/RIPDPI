package com.poyka.ripdpi.data.store

import com.poyka.ripdpi.data.awg.AwgProfileEntity
import com.poyka.ripdpi.data.awg.AwgProfileReadStore
import com.poyka.ripdpi.data.awg.AwgSecrets
import com.poyka.ripdpi.data.awg.AwgStoredRecord
import com.poyka.ripdpi.data.database.ProfileDatabase
import com.poyka.ripdpi.data.persistence.AwgCredentialRows
import com.poyka.ripdpi.data.persistence.AwgProfileWithCredential
import com.poyka.ripdpi.data.persistence.ProfileRecordCipher
import com.poyka.ripdpi.data.persistence.ProfileRecordDao
import com.poyka.ripdpi.data.persistence.readCredential
import com.poyka.ripdpi.data.secret.UnreadableCredentialException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class RoomAwgProfileReadStore
    @Inject
    constructor(
        private val database: ProfileDatabase,
        private val records: ProfileRecordDao,
        private val cipher: ProfileRecordCipher,
    ) : AwgProfileReadStore {
        override suspend fun load(id: String) =
            database.read { rows ->
                rows.awgProfiles.getProfile(id)?.let { profile -> capture(profile) { rows.awgCredentials.load(id) } }
            }

        override suspend fun list() =
            withContext(Dispatchers.IO) {
                database.initialize()
                records.listAwgProfiles(AwgCredentialRows.Namespace).map(::decode)
            }

        override fun observe() =
            database
                .afterInitialization(records.observeAwgProfiles(AwgCredentialRows.Namespace))
                .map { it.map(::decode) }
                .distinctUntilChanged()
                .flowOn(Dispatchers.IO)

        private fun decode(row: AwgProfileWithCredential) =
            capture(row.profile) {
                val payload = row.payload ?: return@capture null
                val bytes = readCredential { cipher.open(AwgCredentialRows.Namespace, row.profile.id, payload) }
                AwgCredentialRows.decode(bytes)
            }

        private fun capture(
            profile: AwgProfileEntity,
            load: () -> AwgSecrets?,
        ): AwgStoredRecord {
            val secrets =
                try {
                    Result.success(load())
                } catch (error: UnreadableCredentialException) {
                    Result.failure(error)
                }
            return AwgStoredRecord(profile, secrets)
        }
    }
