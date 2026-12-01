package com.poyka.ripdpi.diagnostics

import kotlinx.serialization.Serializable

@Serializable
data class DiagnosticsAppliedSetting(
    val label: String,
    val value: String,
)

data class DiagnosticsCapabilityEvidence(
    val authority: String,
    val summary: String,
    val details: List<DiagnosticsAppliedSetting> = emptyList(),
    val source: String = "diagnostics",
    val updatedAt: Long = 0L,
)
