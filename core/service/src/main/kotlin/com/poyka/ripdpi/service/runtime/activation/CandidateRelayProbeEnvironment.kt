package com.poyka.ripdpi.service.runtime.activation

/** Only runtime inputs relevant to candidate resolution; never includes profile secrets. */
data class CandidateRelayProbeEnvironment(
    val vpnProtectionRequired: Boolean,
    val tlsProfile: String,
    val featureFlags: Map<String, Boolean>,
    val quicBindLowPort: Boolean,
    val quicMigrateAfterHandshake: Boolean,
)
