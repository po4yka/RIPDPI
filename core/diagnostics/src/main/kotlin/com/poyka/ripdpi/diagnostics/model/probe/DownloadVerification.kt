package com.poyka.ripdpi.diagnostics.model.probe

import kotlinx.serialization.Serializable

@Serializable
data class DownloadVerification(
    val expectedBodyBytes: Int,
    val sha256: String,
    val echComparisonIp: String? = null,
)
