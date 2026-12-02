package com.poyka.ripdpi.services

import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.NetworkHandoverStates
import com.poyka.ripdpi.data.ServiceEvent
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.network.LocalNetworkPermission
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.service.lifecycle.controller.ServiceController
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartRejectionReason
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartRejectionReason.DnsSettingsUpdatePending
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartRejectionReason.ForegroundServiceBlocked
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartRejectionReason.NotificationsPermissionMissing
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartRejectionReason.VpnConsentMissing
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartResult
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchStateStore
import com.poyka.ripdpi.startup.AppStartupReadiness
import com.poyka.ripdpi.startup.AppStartupReadinessState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

enum class QuickTileVisualState {
    Active,
    Reconnecting,
    Blocked,
    Inactive,
    Unavailable,
}

internal interface QuickTileHost {
    fun renderTileState(
        state: QuickTileVisualState,
        managedByAndroid: Boolean = false,
    )

    fun showStartFailure(senderName: String)

    fun launchStartResolution()

    fun vpnPermissionRequired(): Boolean
}

internal class QuickTileController(
    private val appStartupReadiness: AppStartupReadiness,
    private val appSettingsRepository: AppSettingsRepository,
    private val serviceController: ServiceController,
    private val serviceStateStore: ServiceStateStore,
    private val serviceStartPreflight: ServiceStartPreflight,
    private val hardKillSwitch: AndroidHardKillSwitchStateStore,
) {
    private var statusJob: Job? = null
    private var eventsJob: Job? = null
    private var managedByAndroid = false
    private var currentTileState: QuickTileVisualState? = null

    fun onStartListening(
        host: QuickTileHost,
        scope: CoroutineScope,
    ) {
        clearSubscriptions()
        serviceController.refreshHardKillSwitchState()
        updateStatus(host)

        statusJob =
            scope.launch {
                val recoveringMode =
                    serviceStateStore.telemetry
                        .map { snapshot ->
                            snapshot.mode.takeIf { NetworkHandoverStates.isInProgress(snapshot.networkHandoverState) }
                        }.distinctUntilChanged()
                combine(serviceStateStore.status, hardKillSwitch.snapshot, recoveringMode) { _, _, _ -> Unit }.collect {
                    updateStatus(host)
                }
            }

        eventsJob =
            scope.launch {
                serviceStateStore.events.collect { event ->
                    when (event) {
                        is ServiceEvent.Failed -> {
                            if (event.reason == FailureReason.PermissionLost(LocalNetworkPermission)) {
                                host.launchStartResolution()
                            } else if (serviceStateStore.status.value.first != AppStatus.Blocked) {
                                host.showStartFailure(event.sender.senderName)
                            }
                            updateStatus(host)
                        }

                        is ServiceEvent.PermissionRevoked -> {
                        }
                    }
                }
            }
    }

    fun onStopListening() {
        clearSubscriptions()
    }

    fun onClick(
        host: QuickTileHost,
        actionScope: CoroutineScope,
    ) {
        if (isManagedVpn()) {
            updateStatus(host)
            return
        }
        if (currentTileState == QuickTileVisualState.Unavailable) {
            return
        }

        if (currentTileState == QuickTileVisualState.Inactive) render(host, QuickTileVisualState.Active)
        render(host, QuickTileVisualState.Unavailable)

        when (serviceStateStore.status.value.first) {
            AppStatus.Halted -> {
                actionScope.launch {
                    if (appStartupReadiness.readiness.value != AppStartupReadinessState.Ready) {
                        updateStatus(host)
                        host.launchStartResolution()
                        return@launch
                    }

                    val settings = appSettingsRepository.snapshot()
                    val mode = Mode.fromString(settings.ripdpiMode.ifEmpty { Mode.VPN.preferenceValue })

                    if (needsPermissionResolution(mode, host)) {
                        updateStatus(host)
                        host.launchStartResolution()
                        return@launch
                    }

                    if (serviceStartPreflight.check(mode) ==
                        LocalNetworkStartPreflightResult.LocalNetworkPermissionRequired
                    ) {
                        updateStatus(host)
                        host.launchStartResolution()
                        return@launch
                    }

                    when (val result = serviceController.start(mode)) {
                        is ServiceStartResult.Accepted -> Unit
                        is ServiceStartResult.MaintenanceAccepted -> error("Expected a mode-bound user start")
                        is ServiceStartResult.Rejected -> handleStartRejected(host, result)
                    }
                }
            }

            // Reconnecting is an in-flight resume: a tile tap stops it, same as Running.
            AppStatus.Blocked,
            AppStatus.Reconnecting,
            AppStatus.Running,
            -> {
                actionScope.launch { serviceController.stop() }
            }
        }
    }

    private fun needsPermissionResolution(
        mode: Mode,
        host: QuickTileHost,
    ): Boolean = mode == Mode.VPN && host.vpnPermissionRequired()

    private fun handleStartRejected(
        host: QuickTileHost,
        result: ServiceStartResult.Rejected,
    ) {
        updateStatus(host)
        when (result.reason) {
            NotificationsPermissionMissing,
            VpnConsentMissing,
            -> {
                host.launchStartResolution()
            }

            ServiceStartRejectionReason.PausePending, ServiceStartRejectionReason.Superseded -> {
                host
                    .showStartFailure(
                        result.mode.senderName,
                    )
            }

            DnsSettingsUpdatePending -> {
                host.showStartFailure(result.mode.senderName)
            }

            is ForegroundServiceBlocked -> {
                host.showStartFailure(result.mode.senderName)
            }
        }
    }

    private fun updateStatus(host: QuickTileHost) {
        val (status, mode) = serviceStateStore.status.value
        val telemetry = serviceStateStore.telemetry.value
        val state =
            when (status) {
                AppStatus.Blocked -> {
                    QuickTileVisualState.Blocked
                }

                AppStatus.Halted -> {
                    QuickTileVisualState.Inactive
                }

                AppStatus.Reconnecting -> {
                    QuickTileVisualState.Reconnecting
                }

                AppStatus.Running -> {
                    if (telemetry.mode == mode && NetworkHandoverStates.isInProgress(telemetry.networkHandoverState)) {
                        QuickTileVisualState.Reconnecting
                    } else {
                        QuickTileVisualState.Active
                    }
                }
            }
        render(host, state)
    }

    private fun render(
        host: QuickTileHost,
        state: QuickTileVisualState,
    ) {
        val managed = isManagedVpn()
        if (currentTileState == state && managedByAndroid == managed) {
            return
        }
        currentTileState = state
        managedByAndroid = managed
        host.renderTileState(state, managed)
    }

    private fun isManagedVpn(): Boolean {
        val (status, mode) = serviceStateStore.status.value
        return mode == Mode.VPN && status != AppStatus.Halted && hardKillSwitch.snapshot.value.isEnabled
    }

    private fun clearSubscriptions() {
        statusJob?.cancel()
        statusJob = null
        eventsJob?.cancel()
        eventsJob = null
    }

    private val Mode.senderName: String
        get() =
            when (this) {
                Mode.VPN -> Sender.VPN.senderName
                Mode.Proxy -> Sender.Proxy.senderName
            }
}
