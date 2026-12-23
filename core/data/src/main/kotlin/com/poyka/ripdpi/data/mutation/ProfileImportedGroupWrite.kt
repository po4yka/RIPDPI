package com.poyka.ripdpi.data.mutation

import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupType
import com.poyka.ripdpi.data.database.ProfileRows
import com.poyka.ripdpi.data.withNewOwnershipGeneration

internal fun ProfileRows.addImportedGroup(
    group: ProxyGroup,
    profileId: String,
) {
    val member = group.members.single()
    require(group.type == ProxyGroupType.BASIC && !group.isSelector && group.subscription == null)
    require(member.id == profileId && member.groupId == group.id)
    val current = groups.list()
    require(current.none { it.id == group.id }) { "Imported group already exists" }
    groups.replace(current + group.copy(order = current.size).withNewOwnershipGeneration())
}

internal fun ProxyGroup.isImportOf(profileId: String): Boolean =
    type == ProxyGroupType.BASIC && !isSelector && subscription == null && members.singleOrNull()?.id == profileId

internal fun ProfileRows.removeImportedGroup(profileId: String) {
    val current = groups.list()
    val kept = current.filterNot { it.isImportOf(profileId) }
    if (kept.size != current.size) groups.replace(kept)
}
