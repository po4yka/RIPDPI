package com.poyka.ripdpi.diagnostics

import kotlinx.serialization.Serializable

@Serializable
data class DownloadVerification(
    val expectedBodyBytes: Int,
    val sha256: String,
    val echComparisonIp: String? = null,
)
