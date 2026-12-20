package com.poyka.ripdpi.core.codec

import kotlinx.serialization.Serializable

@Serializable
data class RipDpiLogContext(
    val runtimeId: String? = null,
    val mode: String? = null,
    val policySignature: String? = null,
    val fingerprintHash: String? = null,
    val diagnosticsSessionId: String? = null,
)
