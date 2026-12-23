package com.poyka.ripdpi.data.store.awg

import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.awg.AwgActivationObfuscation
import com.poyka.ripdpi.data.awg.AwgActivationRequest
import com.poyka.ripdpi.data.awg.AwgCredentialStore
import com.poyka.ripdpi.data.awg.AwgProfileEntity
import com.poyka.ripdpi.data.awg.AwgProfileReadStore
import com.poyka.ripdpi.data.awg.AwgSecrets
import com.poyka.ripdpi.data.awg.AwgStoredRecord
import com.poyka.ripdpi.data.awg.AwgSubscriptionProfile
import com.poyka.ripdpi.data.awg.requireValidSubscriptionProfiles
import com.poyka.ripdpi.data.mutation.PreparedSubscriptionRefresh
import com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator
import com.poyka.ripdpi.data.mutation.SubscriptionAwgWrite
import com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin
import com.poyka.ripdpi.data.secret.loadReplaceableCredential
import com.poyka.ripdpi.data.wireguard.AmneziaWgWireProfile
import com.poyka.ripdpi.data.wireguard.AwgHeaderProtectionKey
import com.poyka.ripdpi.serialization.RipDpiContractJson
import com.poyka.ripdpi.serialization.RipDpiEncodeDefaultsJson
import com.poyka.ripdpi.serialization.RipDpiStrictJson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A standalone AmneziaWG profile loaded from durable storage.
 *
 * [id] is the stable opaque profile id (reused on every re-connect). [name] is
 * the user-facing label. [request] is the fully-rehydrated activation request,
 * already stamped with [id] as its `profileId`, ready to hand to the service
 * layer's `StandaloneAmneziaWgActivator.activate`.
 */
data class SavedAwgProfile(
    val id: String,
    val name: String,
    val request: AwgActivationRequest,
    /** The subscription group that imported this row; its refresh owns the server, local edits keep the rest. */
    val subscriptionGroupId: String? = null,
    val subscriptionName: String? = null,
) {
    val subscriptionOwned: Boolean get() = subscriptionGroupId != null
}

/**
 * Repository over the durable standalone-AmneziaWG profile store.
 *
 * Owns the **stable-id discipline** that closes the per-activation-UUID deferral
 * in `AmneziaWgProfileViewModel`:
 * - [save] mints an opaque `"awg-<UUID>"` id exactly once (when [existingId] is
 *   `null`); a re-save under an [existingId] updates that row in place, so the
 *   profile keeps its id across edits and re-connects.
 * - [load] / [observeProfiles] rehydrate the persisted [AwgActivationRequest]
 *   and stamp it with the row's stable [AwgProfileEntity.id] as `profileId`, so
 *   the activation request the service layer sees is identical across
 *   re-connects.
 *
 * **Privacy invariant:** the minted id is the opaque UUID form, never derived
 * from the endpoint -- it is the value that reaches native runtime telemetry
 * (network-fingerprint-privacy.md). The endpoint host/port are serialized inside
 * the blob as user config but never logged or exported.
 *
 * **At-rest secrets:** the WireGuard `privateKey` and `presharedKey`, and the AWG 3.x
 * `obfuscation.v3.headerProtectionKey`, are NEVER persisted in the Room blob. They
 * are sealed in [AwgCredentialStore] (AES-256-GCM via AndroidKeyStore, mirroring the
 * WARP credential split) keyed by the stable profile id, then re-injected into the
 * rehydrated request on load. The serialized blob therefore carries no `privateKey`,
 * `presharedKey`, header protection key, or `profileId` -- the id is authoritative
 * on the row, and the secrets are authoritative in the keystore.
 *
 * The stored obfuscation contract is checked before tolerant request decoding.
 * Unsupported rows remain intact and are excluded from activation until refresh or
 * reimport. Encoding uses [RipDpiEncodeDefaultsJson] for a stable blob.
 */
@Singleton
class AwgProfileRepository
    @Inject
    constructor(
        private val readStore: AwgProfileReadStore,
        private val profileMutations: ProfileMutationCoordinator,
    ) {
        private val encodeJson = RipDpiEncodeDefaultsJson
        private val decodeJson = RipDpiContractJson
        private val mutationMutex = Mutex()

        /** Observes supported saved profiles, newest-updated first, each stamped with its stable id. */
        fun observeProfiles(): Flow<List<SavedAwgProfile>> =
            flow {
                profileMutations.recover()
                emitAll(readStore.observe().map { records -> records.mapNotNull { it.toSavedProfile() } })
            }

        /** Loads a supported saved profile by [id], or `null` when absent or incompatible. */
        suspend fun load(id: String): SavedAwgProfile? =
            mutationMutex.withLock {
                profileMutations.recover()
                savedProfile(id)
            }

        /**
         * Commit short cross-store work only while this exact rehydrated request is current.
         * The action must not re-enter this repository. Network work belongs outside this guard.
         * Lock order is AWG row, then subscription group; group transforms cannot suspend.
         */
        suspend fun withCurrentRequest(
            expected: AwgActivationRequest,
            action: suspend () -> Boolean,
        ): Boolean =
            mutationMutex.withLock {
                profileMutations.recover()
                val current = savedProfile(expected.profileId)?.request
                current == expected && action()
            }

        /** Consistent read across journal-owned stores; the action must only read and never re-enter mutation APIs. */
        suspend fun readCurrentRequest(
            expected: AwgActivationRequest,
            action: suspend () -> Boolean,
        ): Boolean =
            mutationMutex.withLock {
                profileMutations.readRecovered {
                    val current = savedProfile(expected.profileId)?.request
                    current == expected && action()
                }
            }

        /** Deletes every saved profile the subscription group [groupId] imported, including unsupported rows. */
        suspend fun deleteSubscriptionProfiles(groupId: String) {
            val ids =
                mutationMutex.withLock {
                    profileMutations.recover()
                    readStore
                        .list()
                        .map { it.profile }
                        .filter { it.subscriptionOrigin().originGroupId() == groupId }
                        .map { it.id }
                }
            ids.forEach { delete(it) }
        }

        private suspend fun savedProfile(id: String): SavedAwgProfile? = readStore.load(id)?.toSavedProfile()

        private suspend fun profileRow(id: String): AwgProfileEntity? = readStore.load(id)?.profile

        private fun AwgStoredRecord.toSavedProfile(): SavedAwgProfile? =
            profile.toSavedProfile(loadReplaceableCredential { secrets.getOrThrow() } ?: AwgSecrets())

        /**
         * Persists [request] under [name], returning the stable profile id used for the row.
         *
         * When [existingId] is `null` a fresh `"awg-<UUID>"` id is minted; otherwise the row
         * with [existingId] is updated in place and its id is reused. The stored blob blanks
         * the request's `profileId` AND both secret fields -- the row id is the single source
         * of truth for the id, and the secrets are sealed in [AwgCredentialStore].
         */
        suspend fun save(
            name: String,
            request: AwgActivationRequest,
            existingId: String? = null,
        ): String =
            mutationMutex.withLock {
                profileMutations.recover()
                val id = existingId ?: generateProfileId()
                val row = profileRow(id)
                saveLocked(
                    name,
                    request,
                    id,
                    row?.subscriptionSource(),
                    ProfileMutationOrigin.SavedEdit,
                )
            }

        /**
         * Updates subscription-owned rows without matching manual or legacy profiles by name.
         * Empty imported private keys are templates; they cannot erase a locally supplied key.
         * One transaction commits all profiles and their credentials. Batch retries are idempotent.
         */
        suspend fun saveSubscriptionProfiles(profiles: List<AwgSubscriptionProfile>): List<SavedAwgProfile> =
            mutationMutex.withLock {
                if (profiles.isEmpty()) return@withLock emptyList()
                val writes = profileMutations.importSubscriptionAwg { prepareSubscriptionWrites(profiles) }
                profileMutations.readRecovered {
                    val stored = readStore.list().associateBy { it.profile.id }
                    writes.map { write ->
                        val saved = checkNotNull(stored[write.profile.id]?.toSavedProfile())
                        check(saved == write.profile.toSavedProfile(write.secrets)) {
                            "Imported AWG profile changed before receipt capture"
                        }
                        saved
                    }
                }
            }

        /** Lock order is AWG then recovery; the preparation callback never re-enters either owner. */
        suspend fun commitSubscriptionRefresh(
            expected: ProxyGroup,
            profiles: List<AwgSubscriptionProfile>,
            prepareGroup: (List<SavedAwgProfile>) -> ProxyGroup,
        ): Boolean =
            mutationMutex.withLock {
                require(profiles.all { it.groupId == expected.id })
                profileMutations.commitSubscriptionRefresh(expected) {
                    val writes = prepareSubscriptionWrites(profiles)
                    PreparedSubscriptionRefresh(
                        prepareGroup(writes.map { checkNotNull(it.profile.toSavedProfile(it.secrets)) }),
                        writes,
                        removedAwgIds = replacedSourceProfiles(expected, profiles),
                    )
                }
            }

        private suspend fun replacedSourceProfiles(
            group: ProxyGroup,
            profiles: List<AwgSubscriptionProfile>,
        ): List<String> {
            val firstRefresh = group.subscription?.let { it.link.isNotBlank() && it.lastUpdated == 0L } == true
            if (!firstRefresh) return emptyList()
            val kept =
                profiles.flatMapTo(mutableSetOf()) { profile ->
                    listOfNotNull(
                        profile.origin,
                        profile.previousMemberId?.let { profile.copy(memberId = it).origin },
                    )
                }
            return readStore.list().map { it.profile }.mapNotNull { row ->
                val origin = row.subscriptionOrigin()
                row.id.takeIf { origin.originGroupId() == group.id && origin !in kept }
            }
        }

        private suspend fun prepareSubscriptionWrites(
            profiles: List<AwgSubscriptionProfile>,
        ): List<SubscriptionAwgWrite> {
            if (profiles.isEmpty()) return emptyList()
            profiles.requireValidSubscriptionProfiles()
            val previousOrigins =
                profiles.associate { profile ->
                    profile.origin to profile.previousMemberId?.let { profile.copy(memberId = it).origin }
                }
            val origins = profiles.map { it.origin }.toSet() + previousOrigins.values.filterNotNull()
            val existingMembers =
                readStore.list().mapNotNull { stored ->
                    stored.profile
                        .subscriptionOrigin()
                        ?.takeIf { it in origins }
                        ?.let { it to stored }
                }
            require(existingMembers.map { it.first }.distinct().size == existingMembers.size) {
                "Stored AWG subscription member identity is ambiguous"
            }
            val existingByOrigin = existingMembers.toMap()
            return profiles.map { profile ->
                val existing = existingByOrigin[profile.origin]
                val id = existing?.profile?.id ?: generateProfileId()
                val previous = previousOrigins[profile.origin]?.let { existingByOrigin[it] }
                val request =
                    mergeSubscriptionRequest(
                        profile,
                        existing?.toSavedProfile()?.request ?: previous?.toSavedProfile()?.request,
                    )
                val keySource = existing ?: previous
                val preserved =
                    if (keySource != null && request.privateKey.isEmpty()) {
                        request.copy(privateKey = (keySource.secrets.getOrThrow() ?: AwgSecrets()).privateKey)
                    } else {
                        request
                    }
                val userName =
                    keySource?.profile?.let { row -> row.name.takeIf { it != row.subscriptionSource()?.name } }
                profileWrite(
                    userName ?: profile.name,
                    preserved,
                    id,
                    SubscriptionSource(profile.origin, profile.name),
                )
            }
        }

        private fun AwgProfileEntity.subscriptionOrigin(): JsonElement? =
            decodeJson.parseToJsonElement(requestJson).jsonObject[SubscriptionOriginKey]

        private fun AwgProfileEntity.subscriptionSource(): SubscriptionSource? {
            val root = decodeJson.parseToJsonElement(requestJson).jsonObject
            val supplied = (root[SubscriptionNameKey] as? JsonPrimitive)?.contentOrNull
            return root[SubscriptionOriginKey]?.let { SubscriptionSource(it, supplied ?: name) }
        }

        private suspend fun saveLocked(
            name: String,
            request: AwgActivationRequest,
            id: String,
            source: SubscriptionSource?,
            mutationOrigin: ProfileMutationOrigin,
        ): String {
            val write = profileWrite(name, request, id, source)
            profileMutations.upsertAwg(
                profileMutations.captureMutation(mutationOrigin),
                profile = write.profile,
                secrets = write.secrets,
            )
            return id
        }

        private fun profileWrite(
            name: String,
            request: AwgActivationRequest,
            id: String,
            source: SubscriptionSource?,
        ): SubscriptionAwgWrite {
            request.obfuscation.requireSupportedProfile()
            val obfuscation = request.obfuscation
            val sanitized =
                request.copy(
                    profileId = "",
                    privateKey = "",
                    presharedKey = "",
                    obfuscation =
                        obfuscation.copy(v3 = obfuscation.v3.copy(headerProtectionKey = AwgHeaderProtectionKey.None)),
                )
            val fields = encodeJson.encodeToJsonElement(sanitized).jsonObject.toMutableMap()
            if (source != null) {
                fields[SubscriptionOriginKey] = source.origin
                fields[SubscriptionNameKey] = JsonPrimitive(source.name)
            }
            return SubscriptionAwgWrite(
                AwgProfileEntity(
                    id = id,
                    name = name,
                    requestJson = JsonObject(fields).toString(),
                    updatedAt = System.currentTimeMillis(),
                ),
                AwgSecrets(
                    privateKey = request.privateKey,
                    presharedKey = request.presharedKey,
                    headerProtectionKey = obfuscation.v3.headerProtectionKey.value,
                ),
            )
        }

        /**
         * Deletes the saved profile identified by [id]; a no-op when it does not exist. Callers refuse a profile the
         * running session uses, so the delete is a saved edit: it neither stops the runtime nor cancels a user pause.
         */
        suspend fun delete(id: String) {
            val preparation = profileMutations.captureMutation(ProfileMutationOrigin.SavedEdit)
            mutationMutex.withLock {
                profileMutations.recover()
                val existing = profileRow(id) ?: return@withLock
                profileMutations.deleteAwg(
                    preparation,
                    existing.id,
                )
                Unit
            }
        }

        private fun AwgProfileEntity.toSavedProfile(secrets: AwgSecrets): SavedAwgProfile? {
            val decoded = supportedStoredRequest() ?: return null
            // Stamp the stable row id as the profileId and re-inject the sealed secrets so the
            // activation request is identical across re-connects and carries the opaque id.
            return SavedAwgProfile(
                id = id,
                name = name,
                request =
                    decoded.copy(
                        profileId = id,
                        privateKey = secrets.privateKey,
                        presharedKey = secrets.presharedKey,
                        obfuscation =
                            decoded.obfuscation.copy(
                                v3 =
                                    decoded.obfuscation.v3.copy(
                                        headerProtectionKey = AwgHeaderProtectionKey(secrets.headerProtectionKey),
                                    ),
                            ),
                    ),
                subscriptionGroupId = subscriptionOrigin().originGroupId(),
                subscriptionName = subscriptionSource()?.name,
            )
        }

        /** Incompatible rows stay intact in Room and the keystore until refresh, reimport, or deletion. */
        private fun AwgProfileEntity.supportedStoredRequest(): AwgActivationRequest? =
            try {
                val root = decodeJson.parseToJsonElement(requestJson) as? JsonObject
                val obfuscation = root?.get("obfuscation") as? JsonObject
                if (obfuscation?.hasSupportedStoredObfuscation() != true) {
                    null
                } else {
                    RipDpiStrictJson
                        .decodeFromJsonElement<AwgActivationObfuscation>(obfuscation)
                        .requireSupportedProfile()
                    decodeJson.decodeFromString<AwgActivationRequest>(requestJson)
                }
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }

        companion object {
            private const val SubscriptionOriginKey = "subscriptionOrigin"
            private const val SubscriptionNameKey = "subscriptionName"

            /**
             * Mints an opaque, non-secret profile id. A random UUID, NOT derived from the
             * endpoint host/port: the id flows into native runtime telemetry, and an
             * endpoint-derived id would leak the peer host into a persisted/telemetry artifact
             * (network-fingerprint-privacy.md).
             */
            fun generateProfileId(): String = "awg-${UUID.randomUUID()}"
        }
    }

private fun mergeSubscriptionRequest(
    incoming: AwgSubscriptionProfile,
    existing: AwgActivationRequest?,
): AwgActivationRequest =
    if (existing == null) {
        incoming.request
    } else {
        incoming.request.copy(
            privateKey = incoming.request.privateKey.ifEmpty { existing.privateKey },
            dnsServers = if (incoming.dnsSpecified) incoming.request.dnsServers else existing.dnsServers,
            allowedIps = if (incoming.allowedIpsSpecified) incoming.request.allowedIps else existing.allowedIps,
            // Subscription formats do not import the editor-owned carrier settings.
            carrier = existing.carrier,
            carrierWsUrl = existing.carrierWsUrl,
        )
    }

private data class SubscriptionSource(
    val origin: JsonElement,
    val name: String,
)

private fun JsonElement?.originGroupId(): String? = (this as? JsonObject)?.get("groupId")?.jsonPrimitive?.content

private fun JsonObject.hasSupportedStoredObfuscation(): Boolean =
    this["wireProfile"] == JsonPrimitive(AmneziaWgWireProfile.ID) &&
        listOf("h1", "h2", "h3", "h4").all { (this[it] as? JsonPrimitive)?.isString == true }
