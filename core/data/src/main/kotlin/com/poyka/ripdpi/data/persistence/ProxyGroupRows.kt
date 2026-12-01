package com.poyka.ripdpi.data.persistence

import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.serialization.RipDpiJson
import kotlinx.serialization.builtins.ListSerializer

internal class ProxyGroupRows(
    private val records: ProfileRecordAccess,
) {
    fun read(): String? = records.read(Namespace, Current)?.decodeToString()

    fun list(): List<ProxyGroup> = read()?.let { RipDpiJson.decodeFromString(Serializer, it) } ?: emptyList()

    fun write(json: String) {
        val groups = RipDpiJson.decodeFromString(Serializer, json)
        records.write(Namespace, Current, json.encodeToByteArray())
        val selection = ProfileSelectionRows(records)
        if (groups.none { it.id == selection.activeGroup() }) selection.setActiveGroup(null)
        selection.clearChoicesOutside(groups.mapTo(mutableSetOf(), ProxyGroup::id))
    }

    fun replace(groups: List<ProxyGroup>) =
        write(RipDpiJson.encodeToString(Serializer, groups.sortedBy(ProxyGroup::order)))

    fun clear() {
        records.clear(Namespace)
        ProfileSelectionRows(records).apply {
            setActiveGroup(null)
            clearChoicesOutside(emptySet())
        }
    }

    companion object {
        const val Namespace = "proxy_groups"
        const val Current = "current"
        val Serializer = ListSerializer(ProxyGroup.serializer())
    }
}
