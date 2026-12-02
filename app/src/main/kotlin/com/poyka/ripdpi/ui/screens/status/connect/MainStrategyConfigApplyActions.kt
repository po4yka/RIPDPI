package com.poyka.ripdpi.ui.screens.status.connect

import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectResult
import com.poyka.ripdpi.service.runtime.coordinator.RunningServiceReconnect
import com.poyka.ripdpi.ui.feature.home.hasUnsupportedVpnDoq
import com.poyka.ripdpi.ui.feature.settings.StrategyConfigApplyResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class MainStrategyConfigApplyActions(
    private val scope: CoroutineScope,
    private val appSettingsRepository: AppSettingsRepository,
    private val currentSettings: () -> AppSettings,
    private val serviceStateStore: ServiceStateStore,
    private val reconnectCoordinator: RunningServiceReconnect,
    private val onReconnectFailure: (RunningReconnectResult.Failed) -> Unit,
    private val onUnsupportedVpnDns: () -> Unit,
) {
    private var restartJob: Job? = null

    fun applySavedStrategyConfig(
        request: com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectRequest,
    ): StrategyConfigApplyResult =
        when {
            serviceStateStore.status.value.first != AppStatus.Running -> {
                StrategyConfigApplyResult.NextSession
            }

            serviceStateStore.status.value.second == Mode.VPN && hasUnsupportedVpnDoq(currentSettings()) -> {
                StrategyConfigApplyResult.UnsupportedVpnDns
            }

            restartJob?.isActive == true -> {
                StrategyConfigApplyResult.RestartAlreadyPending
            }

            else -> {
                val mode = request.mode
                restartJob =
                    scope.launch {
                        if (mode == Mode.VPN && hasUnsupportedVpnDoq(appSettingsRepository.snapshot())) {
                            onUnsupportedVpnDns()
                            return@launch
                        }
                        val result = reconnectCoordinator.reconnect(request)
                        if (result is RunningReconnectResult.Failed) onReconnectFailure(result)
                    }
                StrategyConfigApplyResult.RestartingActiveService
            }
        }

    fun cancelReconnect() {
        reconnectCoordinator.cancelReconnect()
        restartJob?.cancel()
    }
}
