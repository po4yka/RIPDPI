package com.poyka.ripdpi.data

import com.poyka.ripdpi.data.runtime.state.ProfileUtilityReference

data class ProfileUtilityCatalogEntry(
    val reference: ProfileUtilityReference,
    val label: String,
    val groupLabel: String?,
    val kind: String,
)

data class ProfileUtilityCatalog(
    val generation: Long,
    val entries: List<ProfileUtilityCatalogEntry>,
)
