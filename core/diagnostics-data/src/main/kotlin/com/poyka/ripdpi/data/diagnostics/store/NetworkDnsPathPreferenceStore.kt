package com.poyka.ripdpi.data.diagnostics.store

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.NetworkFingerprint
import com.poyka.ripdpi.data.diagnostics.schema.policy.NetworkDnsPathPreferenceEntity
import com.poyka.ripdpi.data.dns.EncryptedDnsPathCandidate
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.network.NetworkFingerprintSummary
import com.poyka.ripdpi.serialization.RipDpiContractJson
import com.poyka.ripdpi.serialization.RipDpiJson
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

interface NetworkDnsPathPreferenceStore {
    suspend fun getPreferredPath(fingerprintHash: String): EncryptedDnsPathCandidate?

    suspend fun clearAll()

    suspend fun deleteForFingerprint(fingerprintHash: String)

    suspend fun rememberPreferredPath(
        fingerprint: NetworkFingerprint,
        path: EncryptedDnsPathCandidate,
        recordedAt: Long? = null,
    ): NetworkDnsPathPreferenceEntity
}

@Singleton
class DefaultNetworkDnsPathPreferenceStore
    @Inject
    constructor(
        private val recordStore: NetworkDnsPathPreferenceRecordStore,
        private val clock: DiagnosticsHistoryClock,
    ) : NetworkDnsPathPreferenceStore {
        private val json =
            RipDpiContractJson

        override suspend fun getPreferredPath(fingerprintHash: String): EncryptedDnsPathCandidate? =
            recordStore
                .getNetworkDnsPathPreference(fingerprintHash)
                ?.decodePath(json)

        override suspend fun clearAll() {
            recordStore.clearNetworkDnsPathPreferences()
        }

        override suspend fun deleteForFingerprint(fingerprintHash: String) {
            recordStore.deleteNetworkDnsPathPreferencesForFingerprint(fingerprintHash)
        }

        override suspend fun rememberPreferredPath(
            fingerprint: NetworkFingerprint,
            path: EncryptedDnsPathCandidate,
            recordedAt: Long?,
        ): NetworkDnsPathPreferenceEntity {
            val fingerprintHash = fingerprint.scopeKey()
            val existing = recordStore.getNetworkDnsPathPreference(fingerprintHash)
            val effectiveRecordedAt = recordedAt ?: clock.now()
            val persisted =
                NetworkDnsPathPreferenceEntity(
                    id = existing?.id ?: 0L,
                    fingerprintHash = fingerprintHash,
                    summaryJson = json.encodeToString(NetworkFingerprintSummary.serializer(), fingerprint.summary()),
                    pathJson = json.encodeToString(EncryptedDnsPathCandidate.serializer(), path),
                    updatedAt = effectiveRecordedAt,
                )
            val id = recordStore.upsertNetworkDnsPathPreference(persisted)
            recordStore.pruneNetworkDnsPathPreferences()
            return persisted.copy(id = if (persisted.id > 0L) persisted.id else id)
        }
    }

fun NetworkDnsPathPreferenceEntity.decodePath(json: Json = RipDpiJson): EncryptedDnsPathCandidate? =
    runCatching {
        json.decodeFromString(EncryptedDnsPathCandidate.serializer(), pathJson)
    }.onFailure { Logger.w(it, tag = LogTags.DIAGNOSTICS) { "Failed to decode DNS path candidate" } }.getOrNull()

fun NetworkDnsPathPreferenceEntity.decodeSummary(json: Json = RipDpiJson): NetworkFingerprintSummary? =
    runCatching {
        json.decodeFromString(NetworkFingerprintSummary.serializer(), summaryJson)
    }.onFailure {
        Logger.w(
            it,
            tag = LogTags.DIAGNOSTICS,
        ) { "Failed to decode network fingerprint summary" }
    }.getOrNull()

@Module
@InstallIn(SingletonComponent::class)
abstract class NetworkDnsPathPreferenceStoreModule {
    @Binds
    @Singleton
    abstract fun bindNetworkDnsPathPreferenceStore(
        store: DefaultNetworkDnsPathPreferenceStore,
    ): NetworkDnsPathPreferenceStore
}
