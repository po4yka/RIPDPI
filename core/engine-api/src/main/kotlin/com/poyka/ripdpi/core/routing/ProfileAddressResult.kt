package com.poyka.ripdpi.core.routing

import kotlinx.serialization.Serializable

@Serializable
data class ProfileAddressResult(
    val reason: String,
    val groupIndex: Int? = null,
    val rule: String? = null,
    val excludedGroupIndex: Int? = null,
    val excludedRule: String? = null,
    val excludedReason: String? = null,
)
