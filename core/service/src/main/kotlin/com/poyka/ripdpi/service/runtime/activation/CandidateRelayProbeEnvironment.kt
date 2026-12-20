package com.poyka.ripdpi.service.runtime.activation

import com.poyka.ripdpi.core.ownedRelayQuicMigrationConfig
import com.poyka.ripdpi.data.strategy.normalizeTlsFingerprintProfile
import com.poyka.ripdpi.proto.AppSettings
import java.util.Collections

/** Only runtime inputs relevant to candidate resolution; never includes profile secrets. */
data class CandidateRelayProbeEnvironment(
    val vpnProtectionRequired: Boolean,
    val tlsProfile: String,
    val featureFlags: Map<String, Boolean>,
    val quicBindLowPort: Boolean,
    val quicMigrateAfterHandshake: Boolean,
) {
    internal companion object {
        fun capture(
            vpnActive: Boolean,
            settings: AppSettings,
            flags: Map<String, Boolean>,
        ): CandidateRelayProbeEnvironment {
            val migration = settings.ownedRelayQuicMigrationConfig()
            return CandidateRelayProbeEnvironment(
                vpnActive,
                normalizeTlsFingerprintProfile(settings.tlsFingerprintProfile),
                Collections.unmodifiableMap(flags.toMap()),
                migration.bindLowPort,
                migration.migrateAfterHandshake,
            )
        }
    }
}
