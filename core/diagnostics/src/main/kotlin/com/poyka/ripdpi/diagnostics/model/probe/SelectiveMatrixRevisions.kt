package com.poyka.ripdpi.diagnostics.model.probe

import kotlinx.serialization.Serializable

@Serializable
data class SelectiveMatrixRevisions(
    val targetSet: String,
    val probeParameters: String,
    val appConfiguration: String,
)
