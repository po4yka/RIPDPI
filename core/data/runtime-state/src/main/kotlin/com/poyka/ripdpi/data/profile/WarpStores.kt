package com.poyka.ripdpi.data.profile

import android.content.Context
import com.poyka.ripdpi.data.runtime.PauseIntentAuthority
import com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef
import com.poyka.ripdpi.data.secret.UnreadableCredentialException
import com.poyka.ripdpi.data.secret.commitOrThrow
import com.poyka.ripdpi.data.secret.logUnreadableCredential
import com.poyka.ripdpi.data.warp.DefaultWarpProfileId
import com.poyka.ripdpi.data.warp.WarpAccountKindConsumerFree
import com.poyka.ripdpi.data.warp.WarpSetupStateNotConfigured
import com.poyka.ripdpi.data.warp.normalizeWarpAccountKind
import com.poyka.ripdpi.data.warp.normalizeWarpSetupState
import com.poyka.ripdpi.serialization.RipDpiJson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class WarpProfile(
    val id: String = DefaultWarpProfileId,
    val accountKind: String = WarpAccountKindConsumerFree,
    val displayName: String = "",
    val zeroTrustOrg: String = "",
    val setupState: String = WarpSetupStateNotConfigured,
    val lastProvisionedAtEpochMillis: Long? = null,
)

@Serializable
data class WarpCredentials(
    val profileId: String = DefaultWarpProfileId,
    val deviceId: String,
    val accessToken: String,
    val accountId: String? = null,
    val accountKind: String = WarpAccountKindConsumerFree,
    val displayName: String = "",
    val zeroTrustOrg: String = "",
    val license: String? = null,
    val refreshToken: String? = null,
    val clientId: String? = null,
    val privateKey: String? = null,
    val publicKey: String? = null,
    val peerPublicKey: String? = null,
    val interfaceAddressV4: String? = null,
    val interfaceAddressV6: String? = null,
    val updatedAtEpochMillis: Long = System.currentTimeMillis(),
)

@Serializable
data class WarpEndpointCacheEntry(
    val profileId: String = DefaultWarpProfileId,
    val networkScopeKey: String,
    val host: String? = null,
    val ipv4: String? = null,
    val ipv6: String? = null,
    val port: Int,
    val source: String = "scanner",
    val rttMs: Long? = null,
    val updatedAtEpochMillis: Long = System.currentTimeMillis(),
)

const val GlobalWarpEndpointScopeKey: String = "__global__"

interface WarpProfileStore {
    suspend fun load(profileId: String): WarpProfile?

    suspend fun loadAll(): List<WarpProfile>

    suspend fun save(profile: WarpProfile)

    suspend fun remove(profileId: String)

    suspend fun activeProfileId(): String?

    suspend fun setActiveProfileId(profileId: String?)

    /** The original selector reservation is checked after I/O dispatch, at the synchronous pointer commit. */
    suspend fun setActiveProfileIdOwned(
        profileId: String?,
        authority: PauseIntentAuthority,
        reference: PauseAuthorityRef,
        commandId: String,
    ): Boolean

    suspend fun clearAll()
}

interface WarpCredentialStore {
    suspend fun load(profileId: String): WarpCredentials?

    suspend fun loadAll(): List<WarpCredentials>

    suspend fun save(
        profileId: String,
        credentials: WarpCredentials,
    )

    suspend fun clear(profileId: String)

    suspend fun clearAll()
}

interface WarpEndpointStore {
    suspend fun load(
        profileId: String,
        networkScopeKey: String,
    ): WarpEndpointCacheEntry?

    suspend fun loadAll(profileId: String): List<WarpEndpointCacheEntry>

    suspend fun save(entry: WarpEndpointCacheEntry)

    suspend fun clear(
        profileId: String,
        networkScopeKey: String,
    )

    suspend fun clearProfile(profileId: String)

    suspend fun clearAll()
}

@Singleton
class SharedPreferencesWarpProfileStore
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : WarpProfileStore {
        private val preferences = context.getSharedPreferences(ProfilePrefsName, Context.MODE_PRIVATE)
        private val json = RipDpiJson

        override suspend fun load(profileId: String): WarpProfile? =
            preferences.getString(prefKey(profileId), null)?.let {
                json.decodeFromString<WarpProfile>(it)
            }

        override suspend fun loadAll(): List<WarpProfile> =
            preferences.all.entries
                .asSequence()
                .filter { (key, value) -> key.startsWith(ProfileKeyPrefix) && value is String }
                .mapNotNull { (_, value) ->
                    runCatching {
                        json.decodeFromString<WarpProfile>(value as String)
                    }.getOrNull()
                }.sortedBy(WarpProfile::id)
                .toList()

        override suspend fun save(profile: WarpProfile) {
            val normalized =
                profile.copy(
                    id = profile.id.ifBlank { DefaultWarpProfileId },
                    accountKind = normalizeWarpAccountKind(profile.accountKind),
                    setupState = normalizeWarpSetupState(profile.setupState),
                )
            withContext(Dispatchers.IO) {
                preferences
                    .edit()
                    .putString(
                        prefKey(normalized.id),
                        json.encodeToString(WarpProfile.serializer(), normalized),
                    ).commitOrThrow()
            }
        }

        override suspend fun remove(profileId: String) {
            withContext(Dispatchers.IO) { preferences.edit().remove(prefKey(profileId)).commitOrThrow() }
        }

        override suspend fun activeProfileId(): String? =
            preferences.getString(ActiveProfileKey, null)?.takeIf(String::isNotBlank)

        override suspend fun setActiveProfileId(profileId: String?) {
            withContext(Dispatchers.IO) {
                preferences
                    .edit()
                    .also { editor ->
                        if (profileId.isNullOrBlank()) {
                            editor.remove(ActiveProfileKey)
                        } else {
                            editor.putString(ActiveProfileKey, profileId)
                        }
                    }.commitOrThrow()
            }
        }

        override suspend fun setActiveProfileIdOwned(
            profileId: String?,
            authority: PauseIntentAuthority,
            reference: PauseAuthorityRef,
            commandId: String,
        ): Boolean =
            withContext(Dispatchers.IO) {
                authority.intentLinearizer.serialize {
                    if (!(
                            authority.reference() == reference &&
                                authority.snapshotAuthority().command?.commandId == commandId
                        )
                    ) {
                        false
                    } else {
                        preferences
                            .edit()
                            .also { edit ->
                                if (profileId ==
                                    null
                                ) {
                                    edit.remove(ActiveProfileKey)
                                } else {
                                    edit.putString(ActiveProfileKey, profileId)
                                }
                            }.commitOrThrow()
                        true
                    }
                }
            }

        override suspend fun clearAll() {
            withContext(Dispatchers.IO) { preferences.edit().clear().commitOrThrow() }
        }

        private fun prefKey(profileId: String): String = "$ProfileKeyPrefix$profileId"

        private companion object {
            const val ProfilePrefsName = "warp_profiles"
            const val ProfileKeyPrefix = "profile:"
            const val ActiveProfileKey = "active_profile_id"
        }
    }

@Singleton
class KeystoreWarpCredentialStore
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : WarpCredentialStore {
        private val json = RipDpiJson
        private val blobStore =
            KeystoreEncryptedPreferences(
                preferences = context.getSharedPreferences(CredentialsPrefsName, Context.MODE_PRIVATE),
                keyAlias = CredentialsKeyAlias,
            )

        override suspend fun load(profileId: String): WarpCredentials? =
            withContext(Dispatchers.IO) {
                blobStore
                    .getCredentialString(prefKey(profileId))
                    ?.let { payload ->
                        json.decodeFromString<WarpCredentials>(payload).copy(profileId = profileId)
                    }
                    ?: loadLegacy(profileId)
            }

        override suspend fun loadAll(): List<WarpCredentials> =
            withContext(Dispatchers.IO) {
                blobStore
                    .keys()
                    .asSequence()
                    .filter { it.startsWith(CredentialsEntryPrefix) }
                    .mapNotNull { key ->
                        // One unreadable or malformed entry must not hide every other WARP profile.
                        val payload =
                            try {
                                blobStore.getCredentialString(key)
                            } catch (error: UnreadableCredentialException) {
                                logUnreadableCredential("skipped in a WARP list", error)
                                null
                            }
                        payload?.let {
                            runCatching {
                                json.decodeFromString<WarpCredentials>(it).copy(
                                    profileId = key.removePrefix(CredentialsEntryPrefix),
                                )
                            }.getOrNull()
                        }
                    }.sortedBy(WarpCredentials::profileId)
                    .toList()
            }

        override suspend fun save(
            profileId: String,
            credentials: WarpCredentials,
        ) {
            withContext(Dispatchers.IO) {
                blobStore.putString(
                    prefKey(profileId),
                    json.encodeToString(
                        WarpCredentials.serializer(),
                        credentials.copy(
                            profileId = profileId,
                            accountKind = normalizeWarpAccountKind(credentials.accountKind),
                        ),
                    ),
                )
            }
        }

        override suspend fun clear(profileId: String) {
            withContext(Dispatchers.IO) {
                blobStore.remove(prefKey(profileId))
                if (profileId == DefaultWarpProfileId) {
                    blobStore.remove(LegacyCredentialsEntryKey)
                }
            }
        }

        override suspend fun clearAll() {
            withContext(Dispatchers.IO) { blobStore.clear() }
        }

        private fun loadLegacy(profileId: String): WarpCredentials? {
            if (profileId != DefaultWarpProfileId) {
                return null
            }
            return blobStore
                .getCredentialString(LegacyCredentialsEntryKey)
                ?.let { json.decodeFromString<WarpCredentials>(it).copy(profileId = profileId) }
        }

        private fun prefKey(profileId: String): String = "$CredentialsEntryPrefix$profileId"

        private companion object {
            const val CredentialsPrefsName = "warp_credentials_secure"
            const val LegacyCredentialsEntryKey = "warp_credentials"
            const val CredentialsEntryPrefix = "warp_credentials:"
            const val CredentialsKeyAlias = "ripdpi_warp_credentials"
        }
    }

@Singleton
class SharedPreferencesWarpEndpointStore
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : WarpEndpointStore {
        private val preferences = context.getSharedPreferences(EndpointPrefsName, Context.MODE_PRIVATE)
        private val json = RipDpiJson

        override suspend fun load(
            profileId: String,
            networkScopeKey: String,
        ): WarpEndpointCacheEntry? =
            preferences.getString(prefKey(profileId, normalizeScopeKey(networkScopeKey)), null)?.let {
                json.decodeFromString<WarpEndpointCacheEntry>(it)
            } ?: loadLegacy(profileId, normalizeScopeKey(networkScopeKey))

        override suspend fun loadAll(profileId: String): List<WarpEndpointCacheEntry> =
            preferences.all.entries
                .asSequence()
                .filter { (key, value) -> key.startsWith("endpoint:$profileId:") && value is String }
                .mapNotNull { (_, value) ->
                    runCatching {
                        json.decodeFromString<WarpEndpointCacheEntry>(value as String)
                    }.getOrNull()
                }.sortedBy(WarpEndpointCacheEntry::networkScopeKey)
                .toList()

        override suspend fun save(entry: WarpEndpointCacheEntry) {
            val profileId = entry.profileId.ifBlank { DefaultWarpProfileId }
            val networkScopeKey = normalizeScopeKey(entry.networkScopeKey)
            withContext(Dispatchers.IO) {
                preferences
                    .edit()
                    .putString(
                        prefKey(profileId, networkScopeKey),
                        json.encodeToString(
                            WarpEndpointCacheEntry.serializer(),
                            entry.copy(
                                profileId = profileId,
                                networkScopeKey = networkScopeKey,
                            ),
                        ),
                    ).commitOrThrow()
            }
        }

        override suspend fun clear(
            profileId: String,
            networkScopeKey: String,
        ) {
            withContext(Dispatchers.IO) {
                val scopeKey = normalizeScopeKey(networkScopeKey)
                val entries = preferences.all
                val key = prefKey(profileId, scopeKey)
                val editor = preferences.edit()
                if (!isLegacyEntry(key, entries[key])) {
                    editor.remove(key)
                }
                val legacyKey = legacyPrefKey(scopeKey)
                if (profileId == DefaultWarpProfileId && isLegacyEntry(legacyKey, entries[legacyKey])) {
                    editor.remove(legacyKey)
                }
                editor.commitOrThrow()
            }
        }

        override suspend fun clearProfile(profileId: String) {
            withContext(Dispatchers.IO) {
                val editor = preferences.edit()
                preferences.all
                    .filter { (key, value) ->
                        if (isLegacyEntry(key, value)) {
                            profileId == DefaultWarpProfileId
                        } else {
                            key.startsWith("endpoint:$profileId:")
                        }
                    }.keys
                    .forEach(editor::remove)
                editor.commitOrThrow()
            }
        }

        override suspend fun clearAll() {
            withContext(Dispatchers.IO) { preferences.edit().clear().commitOrThrow() }
        }

        private fun loadLegacy(
            profileId: String,
            networkScopeKey: String,
        ): WarpEndpointCacheEntry? {
            if (profileId != DefaultWarpProfileId) {
                return null
            }
            return preferences.getString(legacyPrefKey(networkScopeKey), null)?.let {
                json.decodeFromString<WarpEndpointCacheEntry>(it).copy(profileId = profileId)
            }
        }

        private fun prefKey(
            profileId: String,
            networkScopeKey: String,
        ): String = "endpoint:$profileId:$networkScopeKey"

        private fun normalizeScopeKey(networkScopeKey: String): String =
            networkScopeKey.takeIf(String::isNotBlank) ?: GlobalWarpEndpointScopeKey

        private fun legacyPrefKey(networkScopeKey: String): String = "endpoint:$networkScopeKey"

        private fun isLegacyEntry(
            key: String,
            value: Any?,
        ): Boolean =
            value is String &&
                runCatching {
                    val entry = json.decodeFromString(WarpEndpointCacheEntry.serializer(), value)
                    key == legacyPrefKey(normalizeScopeKey(entry.networkScopeKey))
                }.getOrDefault(false)

        private companion object {
            const val EndpointPrefsName = "warp_endpoint_cache"
        }
    }
