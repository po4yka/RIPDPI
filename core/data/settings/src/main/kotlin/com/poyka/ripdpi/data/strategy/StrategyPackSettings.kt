package com.poyka.ripdpi.data.strategy

import com.poyka.ripdpi.data.DefaultStrategyPackChannel
import com.poyka.ripdpi.data.DefaultStrategyPackPinnedId
import com.poyka.ripdpi.data.DefaultStrategyPackPinnedVersion
import com.poyka.ripdpi.data.DefaultStrategyPackRefreshPolicy
import com.poyka.ripdpi.data.normalizeStrategyPackChannel
import com.poyka.ripdpi.data.normalizeStrategyPackRefreshPolicy
import com.poyka.ripdpi.proto.AppSettings

data class StrategyPackSettingsModel(
    val channel: String = DefaultStrategyPackChannel,
    val pinnedPackId: String = DefaultStrategyPackPinnedId,
    val pinnedPackVersion: String = DefaultStrategyPackPinnedVersion,
    val refreshPolicy: String = DefaultStrategyPackRefreshPolicy,
    val allowRollbackOverride: Boolean = false,
)

fun AppSettings.toStrategyPackSettingsModel(): StrategyPackSettingsModel =
    StrategyPackSettingsModel(
        channel = normalizeStrategyPackChannel(strategyPackChannel),
        pinnedPackId = strategyPackPinnedId,
        pinnedPackVersion = strategyPackPinnedVersion,
        refreshPolicy = normalizeStrategyPackRefreshPolicy(strategyPackRefreshPolicy),
        allowRollbackOverride = strategyPackAllowRollbackOverride,
    )
