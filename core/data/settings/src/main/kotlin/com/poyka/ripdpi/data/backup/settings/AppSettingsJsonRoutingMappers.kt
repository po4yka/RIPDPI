package com.poyka.ripdpi.data.backup.settings

import com.poyka.ripdpi.data.backup.settings.snapshot.AppSettingsRoutingSnapshot
import com.poyka.ripdpi.data.backup.settings.snapshot.AppSettingsSnapshot
import com.poyka.ripdpi.data.strategy.effectiveAppRoutingEnabledPresetIds
import com.poyka.ripdpi.data.strategy.normalizeActivationFilter
import com.poyka.ripdpi.data.strategy.normalizeAppRoutingPolicyMode
import com.poyka.ripdpi.data.strategy.normalizeDhtMitigationMode
import com.poyka.ripdpi.data.strategy.setGroupActivationFilterCompat
import com.poyka.ripdpi.proto.AppSettings

internal fun AppSettingsSnapshot.withRoutingSnapshot(settings: AppSettings): AppSettingsSnapshot =
    copy(
        routing =
            AppSettingsRoutingSnapshot(
                appRoutingPolicyMode = normalizeAppRoutingPolicyMode(settings.appRoutingPolicyMode),
                appRoutingEnabledPresetIds = settings.effectiveAppRoutingEnabledPresetIds(),
                antiCorrelationEnabled = settings.antiCorrelationEnabled,
                dhtMitigationMode = normalizeDhtMitigationMode(settings.dhtMitigationMode),
            ),
    )

internal fun AppSettings.Builder.applyRoutingSnapshot(snapshot: AppSettingsSnapshot): AppSettings.Builder {
    val routing = snapshot.routing
    return setAppRoutingPolicyMode(normalizeAppRoutingPolicyMode(routing.appRoutingPolicyMode))
        .clearAppRoutingEnabledPresetIds()
        .addAllAppRoutingEnabledPresetIds(
            routing.appRoutingEnabledPresetIds
                .map(String::trim)
                .filter(String::isNotEmpty),
        ).setAntiCorrelationEnabled(routing.antiCorrelationEnabled)
        .setDhtMitigationMode(normalizeDhtMitigationMode(routing.dhtMitigationMode))
        .setGroupActivationFilterCompat(normalizeActivationFilter(snapshot.proxyDesync.groupActivationFilter))
}
