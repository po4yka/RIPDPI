package com.poyka.ripdpi.service.telemetry.snapshot

import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.diagnostics.store.ActiveConnectionPolicy
import com.poyka.ripdpi.data.status.RuntimeFieldTelemetry
import com.poyka.ripdpi.data.status.WinningFamilies
import com.poyka.ripdpi.data.status.winningFamilies
import com.poyka.ripdpi.service.session.config.RuntimeExperimentSelection

internal fun ActiveConnectionPolicy?.winningFamilies(previous: RuntimeFieldTelemetry): WinningFamilies {
    val active = this?.policy ?: return previous.winningFamilies
    return WinningFamilies(
        active.winningTcpStrategyFamily,
        active.winningQuicStrategyFamily,
        active.winningDnsStrategyFamily,
    )
}

internal fun RuntimeExperimentSelection.enrich(snapshot: NativeRuntimeSnapshot): NativeRuntimeSnapshot =
    snapshot.copy(
        strategyPackId = snapshot.strategyPackId ?: this.strategyPackId,
        strategyPackVersion = snapshot.strategyPackVersion ?: this.strategyPackVersion,
        tlsProfileId = snapshot.tlsProfileId ?: this.tlsProfileId,
        tlsProfileCatalogVersion = snapshot.tlsProfileCatalogVersion ?: this.tlsProfileCatalogVersion,
        morphPolicyId = snapshot.morphPolicyId ?: this.morphPolicyId,
        quicMigrationStatus = snapshot.quicMigrationStatus ?: com.poyka.ripdpi.data.QuicMigrationStatusNotAttempted,
    )
