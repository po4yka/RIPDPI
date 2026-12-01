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
