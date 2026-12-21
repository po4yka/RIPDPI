package com.poyka.ripdpi.data.mutation

import com.poyka.ripdpi.data.ProfileUtilityCatalog
import com.poyka.ripdpi.data.ProfileUtilityCatalogEntry
import com.poyka.ripdpi.data.ProxyGroupType
import com.poyka.ripdpi.data.database.ProfileDatabase
import com.poyka.ripdpi.data.persistence.ProfileRecordCipher
import com.poyka.ripdpi.data.persistence.ProfileRecordEntity
import com.poyka.ripdpi.data.persistence.ProxyGroupRows
import com.poyka.ripdpi.data.persistence.RelayProfileRows
import com.poyka.ripdpi.data.persistence.XrayMetadataRows
import com.poyka.ripdpi.data.runtime.PauseIntentAuthority
import com.poyka.ripdpi.data.runtime.state.ProfileUtilityReference
import com.poyka.ripdpi.serialization.RipDpiJson
import java.security.MessageDigest

internal class ProfileUtilityCatalogPublisher(
    private val database: ProfileDatabase,
    private val authority: PauseIntentAuthority,
    private val stores: ProfileMutationStores,
) {
    private val namespaces = listOf(RelayProfileRows.Namespace, XrayMetadataRows.Namespace, ProxyGroupRows.Namespace)
    private var projections = emptyMap<Pair<String, String>, Projection>()
    private var projectedEntries: List<ProfileUtilityCatalogEntry> = emptyList()

    fun invalidate() {
        stores.publishedCatalog.value = null
        authority.profileUtility.invalidateCatalog()
    }

    suspend fun publish() {
        val entries = database.readCatalog(namespaces, ::project)
        val current = checkNotNull(authority.states.value).profileUtility
        val previous = stores.publishedCatalog.value
        if (current.catalogReady && previous != null && previous.generation == current.catalogGeneration) {
            if (entries === previous.entries) return
            if (entries != previous.entries) invalidate()
        }
        val generation = authority.profileUtility.replaceCatalog(entries.mapTo(mutableSetOf()) { it.reference })
        stores.publishedCatalog.value = ProfileUtilityCatalog(generation, entries)
    }

    private fun project(
        rows: List<ProfileRecordEntity>,
        cipher: ProfileRecordCipher,
    ): List<ProfileUtilityCatalogEntry> {
        val digest = MessageDigest.getInstance("SHA-256")
        var reused: ProfileRecordEntity? = null
        var opened = false
        val next =
            rows.associate { row ->
                val key = row.namespace to row.id
                val hash = digest.digest(row.payload)
                val existing = projections[key]?.takeIf { it.hash.contentEquals(hash) }
                if (existing != null && reused == null) reused = row
                key to (existing ?: row.decode(cipher, hash).also { opened = true })
            }
        reused?.run { cipher.open(namespace, id, payload) }
        if (!opened && next.size == projections.size) {
            return projectedEntries
        }
        val native = next.entries.filter { it.key.first == RelayProfileRows.Namespace }.flatMap { it.value.entries }
        val nativeIds = native.mapTo(mutableSetOf()) { (it.reference as ProfileUtilityReference.NativeRelay).profileId }
        val xray = next.entries.filter { it.key.first == XrayMetadataRows.Namespace }.flatMap { it.value.entries }
        val groups = next[ProxyGroupRows.Namespace to ProxyGroupRows.Current]
        val members =
            groups?.entries.orEmpty().filterNot { entry ->
                val ref = entry.reference as ProfileUtilityReference.SelectorMember
                ref in groups?.basicMembers.orEmpty() && ref.memberId in nativeIds
            }
        projections = next
        projectedEntries = native + xray + members
        return projectedEntries
    }

    private fun ProfileRecordEntity.decode(
        cipher: ProfileRecordCipher,
        hash: ByteArray,
    ): Projection {
        val bytes = cipher.open(namespace, id, payload)
        return when (namespace) {
            RelayProfileRows.Namespace -> {
                val profile = RelayProfileRows.decode(bytes)
                val ref = ProfileUtilityReference.NativeRelay(profile.id)
                val entry =
                    ProfileUtilityCatalogEntry(ref, profile.operatorName.ifBlank { profile.id }, null, profile.kind)
                Projection(hash, listOf(entry))
            }

            XrayMetadataRows.Namespace -> {
                val profile = XrayMetadataRows.decode(id, bytes) ?: return Projection(hash, emptyList())
                val ref = ProfileUtilityReference.Xray(profile.profileId)
                val entry = ProfileUtilityCatalogEntry(ref, profile.name.ifBlank { profile.profileId }, null, "xray")
                Projection(hash, listOf(entry))
            }

            else -> {
                val basic = mutableSetOf<ProfileUtilityReference>()
                val entries =
                    RipDpiJson.decodeFromString(ProxyGroupRows.Serializer, bytes.decodeToString()).flatMap { group ->
                        group.members.map { member ->
                            val ref = ProfileUtilityReference.SelectorMember(group.id, member.id)
                            if (group.type == ProxyGroupType.BASIC && !group.isSelector) basic.add(ref)
                            ProfileUtilityCatalogEntry(ref, member.displayName, group.name, "selector")
                        }
                    }
                Projection(hash, entries, basic)
            }
        }
    }

    private class Projection(
        val hash: ByteArray,
        val entries: List<ProfileUtilityCatalogEntry>,
        val basicMembers: Set<ProfileUtilityReference> = emptySet(),
    )
}
