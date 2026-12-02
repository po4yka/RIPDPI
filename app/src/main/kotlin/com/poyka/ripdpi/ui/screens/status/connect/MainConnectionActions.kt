package com.poyka.ripdpi.ui.screens.status.connect

import android.os.SystemClock
import co.touchlab.kermit.Logger
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.ServiceEvent
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef
import com.poyka.ripdpi.data.runtime.state.RuntimeCommandOrigin
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.data.status.displayMessage
import com.poyka.ripdpi.diagnostics.model.strategy.deriveBypassStrategySignature
import com.poyka.ripdpi.diagnostics.model.strategy.stableId
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachKind
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachSummary
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.platform.TrafficStatsReader
import com.poyka.ripdpi.platform.permissions.PermissionIssueUiState
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.lifecycle.controller.ServiceController
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartResult
import com.poyka.ripdpi.ui.feature.diagnostics.strategy.uiEvidenceNote
import com.poyka.ripdpi.ui.feature.diagnostics.strategy.verificationLabelRes
import com.poyka.ripdpi.ui.feature.diagnostics.summary
import com.poyka.ripdpi.ui.feature.home.ConnectionRuntimeState
import com.poyka.ripdpi.ui.feature.home.ConnectionState
import com.poyka.ripdpi.ui.feature.home.MainEffect
import com.poyka.ripdpi.ui.feature.home.StatusApproachSummaryUiState
import com.poyka.ripdpi.ui.feature.home.actuator.strategyPassageFor
import com.poyka.ripdpi.ui.feature.home.calculateTransferredBytes
import com.poyka.ripdpi.ui.feature.home.displayMessage
import com.poyka.ripdpi.ui.feature.home.hasUnsupportedVpnDoq
import com.poyka.ripdpi.ui.feature.home.shouldPollConnectionMetrics
import com.poyka.ripdpi.ui.screens.status.MainMutationRunner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Duration.Companion.ZERO
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

internal class MainConnectionActions(
    private val mutations: MainMutationRunner,
    private val serviceController: ServiceController,
    private val serviceStateStore: ServiceStateStore,
    private val trafficStatsReader: TrafficStatsReader,
    private val stringResolver: StringResolver,
    private val currentSettings: () -> AppSettings,
    private val runtimeState: ConnectionRuntimeStateReducer,
    private val refreshPermissionSnapshot: () -> Unit,
    private val onLocalNetworkRequired: (Mode, Boolean) -> Unit = { _, _ -> },
    private val hasExternalProvider: suspend (Mode) -> Boolean = { false },
) {
    private companion object {
        private const val PercentScale = 100
        private val CONNECTING_TIMEOUT = 30.seconds
    }

    private var connectionMetricsJob: Job? = null
    private var connectingTimeoutJob: Job? = null
    private var lastNotifiedFailure: FailureFeedbackIdentity? = null
    private var failureFeedbackEpoch = 0L
    private var startingVerifiedVpn = false
    private val resultFeedback =
        ConnectionResultFeedback(
            controller = serviceController,
            service = serviceStateStore,
            hapticsEnabled = { !currentSettings().hapticFeedbackDisabled },
            onConnected = { mutations.trySend(MainEffect.ConnectionEstablished) },
        )

    fun initialize() {
        observeStatus()
        observeServiceEvents()
    }

    fun startMode(
        mode: Mode,
        verified: Boolean = false,
    ) = mutations.launch {
        failureFeedbackEpoch++
        resultFeedback.clear()
        if (mode == Mode.VPN && hasUnsupportedVpnDoq(currentSettings())) {
            mutations.trySend(
                MainEffect.ShowError(
                    stringResolver.getString(R.string.dns_custom_doq_unavailable),
                    hapticFeedbackEnabled = !currentSettings().hapticFeedbackDisabled,
                ),
            )
            return@launch
        }
        val attempt = resultFeedback.begin(mode)
        startingVerifiedVpn = verified
        setConnectingState(mode)
        var dispatchCompleted = false
        try {
            when (val result = serviceController.start(mode)) {
                is ServiceStartResult.Accepted -> {
                    resultFeedback.accepted(attempt, result.receipt)
                }

                is ServiceStartResult.MaintenanceAccepted -> {
                    error("Expected a mode-bound user start")
                }

                is ServiceStartResult.Rejected -> {
                    refreshPermissionSnapshot()
                    val message =
                        stringResolver.getString(R.string.failed_to_start, result.mode.startSenderName) +
                            ": " +
                            result.reason.displayMessage(stringResolver)
                    showError(message)
                }
            }
            dispatchCompleted = true
        } finally {
            if (!dispatchCompleted) resultFeedback.clear(attempt)
        }
    }

    fun stop() =
        mutations.launch {
            startingVerifiedVpn = false
            failureFeedbackEpoch++
            resultFeedback.clear()
            val wasConnecting = runtimeState.value.connectionState == ConnectionState.Connecting
            serviceController.stop()
            // An accepted start can still be suspended before the service publishes a
            // non-Halted status. In that window there is no status edge for observeStatus()
            // to consume after Stop, so clear the optimistic Connecting state locally.
            if (wasConnecting) {
                onHalted()
            }
        }

    fun dismissError() {
        failureFeedbackEpoch++
        runtimeState.update { current ->
            if (current.connectionState != ConnectionState.Error) {
                current
            } else {
                current.copy(
                    connectionState = ConnectionState.Disconnected,
                    errorMessage = null,
                    connectingStartedAtMs = null,
                )
            }
        }
    }

    fun showPermissionIssue(issue: PermissionIssueUiState) {
        if (issue.blocking) {
            failureFeedbackEpoch++
            resultFeedback.clear()
            stopConnectionMetricsPolling()
            runtimeState.update {
                it.copy(
                    connectionState = ConnectionState.Disconnected,
                    errorMessage = null,
                    connectingStartedAtMs = null,
                    connectionStartedAtMs = null,
                    baselineTransferredBytes = 0L,
                    dataTransferred = 0L,
                    connectionDuration = ZERO,
                )
            }
        }
        mutations.trySend(
            MainEffect.ShowError(issue.message, hapticFeedbackEnabled = !currentSettings().hapticFeedbackDisabled),
        )
    }

    suspend fun buildApproachSummary(
        settings: AppSettings,
        activeMode: Mode,
        approachStats: List<BypassApproachSummary>,
    ): StatusApproachSummaryUiState {
        val strategySignature =
            deriveBypassStrategySignature(
                settings = settings,
                routeGroup =
                    serviceStateStore.telemetry.value.proxyTelemetry.lastRouteGroup
                        ?.toString(),
                modeOverride = activeMode,
            )
        val strategyId = strategySignature.stableId()
        val strategySummary =
            approachStats.firstOrNull {
                it.approachId.kind == BypassApproachKind.Strategy && it.approachId.value == strategyId
            }
        val profileSummary =
            settings.diagnosticsActiveProfileId
                .takeIf { it.isNotBlank() }
                ?.let { profileId ->
                    approachStats.firstOrNull {
                        it.approachId.kind == BypassApproachKind.Profile && it.approachId.value == profileId
                    }
                }
        // Stats only add evidence: the strategy is in use even before any scan or session recorded it.
        val summary = strategySummary ?: profileSummary
        return StatusApproachSummaryUiState(
            // Always the strategy in use: a diagnostics profile name is not a bypass strategy.
            title = strategySignature.chainSummary,
            facets = strategySignature.localizedStatusStrategyFacets(stringResolver),
            passage = strategyPassageFor(settings).takeUnless { hasExternalProvider(activeMode) },
            verification = summary?.let { stringResolver.getString(it.verificationLabelRes()) }.orEmpty(),
            successRate =
                summary?.validatedSuccessRate?.let { "${(it * PercentScale).toInt()}%" } ?: "Not evaluated",
            supportingText =
                summary
                    ?.let {
                        buildString {
                            append(
                                if (it.currentStrategyAssessment != null) {
                                    it.uiEvidenceNote(stringResolver)
                                } else {
                                    it.lastValidatedResult ?: "No validated diagnostics run yet"
                                },
                            )
                            append(" · ")
                            append("${it.usageCount} runtime session(s)")
                        }
                    }.orEmpty(),
        )
    }

    private fun observeStatus() {
        mutations.launch {
            var previous: AppStatus? = null
            serviceStateStore.status.collect { (status, mode) ->
                when (status) {
                    AppStatus.Running -> {
                        onConnected()
                        resultFeedback.observedRunning(mode)
                    }

                    AppStatus.Halted -> {
                        if (previous == AppStatus.Blocked) runtimeState.update { ConnectionRuntimeState() }
                        onHalted()
                    }

                    // Reconnecting is surfaced as a Connecting actuator purely by
                    // resolveEffectiveConnectionState (single source of truth); no
                    // runtime-state mutation is needed here, and the terminal
                    // Running/Halted edge resolves the state.
                    AppStatus.Blocked -> {
                        stopConnectionMetricsPolling()
                    }

                    AppStatus.Reconnecting -> {}
                }
                previous = status
                refreshPermissionSnapshot()
            }
        }
    }

    private fun observeServiceEvents() {
        mutations.launch {
            serviceStateStore.events.collect { event ->
                when (event) {
                    is ServiceEvent.Failed -> {
                        onServiceFailed(event.sender, event.reason)
                    }

                    is ServiceEvent.PermissionRevoked -> {
                        resultFeedback.clear()
                        refreshPermissionSnapshot()
                    }
                }
            }
        }
    }

    private fun startConnectingTimeout(mode: Mode) {
        connectingTimeoutJob?.cancel()
        connectingTimeoutJob =
            mutations.launch {
                delay(CONNECTING_TIMEOUT)
                if (runtimeState.value.connectionState == ConnectionState.Connecting) {
                    connectingTimeoutJob = null
                    Logger.w(tag = LogTags.UI) {
                        "connection_start_timeout mode=$mode timeoutMs=${CONNECTING_TIMEOUT.inWholeMilliseconds} " +
                            "serviceStatus=${serviceStateStore.status.value.first}"
                    }
                    showError(stringResolver.getString(R.string.connection_timed_out))
                }
            }
    }

    private fun cancelConnectingTimeout() {
        connectingTimeoutJob?.cancel()
        connectingTimeoutJob = null
    }

    private fun onConnected() {
        startingVerifiedVpn = false
        failureFeedbackEpoch++
        cancelConnectingTimeout()
        val baselineBytes = currentTransferredBytes()
        val connectedAtMs = SystemClock.elapsedRealtime()

        runtimeState.update { current ->
            if (current.connectionState == ConnectionState.Connected && current.connectionStartedAtMs != null) {
                current
            } else {
                current.copy(
                    connectionState = ConnectionState.Connected,
                    errorMessage = null,
                    connectingStartedAtMs = null,
                    connectionStartedAtMs = connectedAtMs,
                    baselineTransferredBytes = baselineBytes,
                    dataTransferred = 0L,
                    connectionDuration = ZERO,
                )
            }
        }
        startConnectionMetricsPolling()
    }

    private fun onHalted() {
        resultFeedback.clear()
        cancelConnectingTimeout()
        stopConnectionMetricsPolling()
        runtimeState.update { current ->
            if (current.connectionState == ConnectionState.Error) {
                current.copy(
                    connectionStartedAtMs = null,
                    connectingStartedAtMs = null,
                    baselineTransferredBytes = 0L,
                    dataTransferred = 0L,
                    connectionDuration = ZERO,
                )
            } else {
                ConnectionRuntimeState()
            }
        }
    }

    private suspend fun onServiceFailed(
        sender: Sender,
        reason: FailureReason,
    ) {
        if (reason == FailureReason.PermissionLost(com.poyka.ripdpi.data.network.LocalNetworkPermission)) {
            val resumeVerification = startingVerifiedVpn
            startingVerifiedVpn = false
            if (showError(stringResolver.getString(R.string.permissions_local_network_needed))) {
                onLocalNetworkRequired(if (sender == Sender.VPN) Mode.VPN else Mode.Proxy, resumeVerification)
            }
            return
        }
        val detail =
            if (reason == FailureReason.AmneziaWgUnreachable) {
                stringResolver.getString(R.string.failure_awg_unreachable)
            } else {
                reason.displayMessage
            }
        val message =
            if (sender == Sender.VPN && serviceStateStore.status.value.first == AppStatus.Blocked) {
                detail
            } else {
                stringResolver.getString(R.string.failed_to_start, sender.senderName) + ": $detail"
            }
        showError(message)
    }

    private suspend fun showError(message: String): Boolean {
        val epoch = ++failureFeedbackEpoch
        val hapticFeedbackEnabled = !currentSettings().hapticFeedbackDisabled
        resultFeedback.clear()
        val repeatedMessage =
            runtimeState.value.let { it.connectionState == ConnectionState.Error && it.errorMessage == message }
        cancelConnectingTimeout()
        stopConnectionMetricsPolling()
        runtimeState.update {
            it.copy(
                connectionState = ConnectionState.Error,
                errorMessage = message,
                connectingStartedAtMs = null,
                connectionStartedAtMs = null,
                baselineTransferredBytes = 0L,
                dataTransferred = 0L,
                connectionDuration = ZERO,
            )
        }
        val identity = serviceController.failureFeedbackIdentity()
        if (epoch != failureFeedbackEpoch) return false
        val newUserAttempt = identity != null && lastNotifiedFailure != null && identity != lastNotifiedFailure
        if (!repeatedMessage || newUserAttempt) {
            lastNotifiedFailure = identity
            mutations.trySend(MainEffect.ShowError(message, hapticFeedbackEnabled = hapticFeedbackEnabled))
        }
        return true
    }

    private fun setConnectingState(mode: Mode) {
        stopConnectionMetricsPolling()
        runtimeState.update {
            it.copy(
                connectionState = ConnectionState.Connecting,
                errorMessage = null,
                connectingStartedAtMs = SystemClock.elapsedRealtime(),
                connectionStartedAtMs = null,
                baselineTransferredBytes = 0L,
                dataTransferred = 0L,
                connectionDuration = ZERO,
            )
        }
        startConnectingTimeout(mode)
    }

    private fun startConnectionMetricsPolling() {
        if (!shouldPollConnectionMetrics(runtimeState.value.connectionState)) {
            stopConnectionMetricsPolling()
            return
        }
        if (connectionMetricsJob?.isActive == true) {
            return
        }

        refreshConnectionMetrics()
        connectionMetricsJob =
            mutations.launch {
                while (true) {
                    delay(1.seconds)
                    refreshConnectionMetrics()
                }
            }
    }

    private fun stopConnectionMetricsPolling() {
        connectionMetricsJob?.cancel()
        connectionMetricsJob = null
    }

    private fun refreshConnectionMetrics() {
        val state = runtimeState.value
        state.connectionStartedAtMs ?: return
        if (!shouldPollConnectionMetrics(state.connectionState)) {
            return
        }

        val nowMs = SystemClock.elapsedRealtime()
        val totalBytes = currentTransferredBytes()
        runtimeState.update { current ->
            val currentStartedAtMs = current.connectionStartedAtMs ?: return@update current
            if (current.connectionState != ConnectionState.Connected) {
                current
            } else {
                current.copy(
                    connectionDuration = (nowMs - currentStartedAtMs).coerceAtLeast(0L).milliseconds,
                    dataTransferred =
                        calculateTransferredBytes(
                            totalBytes = totalBytes,
                            baselineBytes = current.baselineTransferredBytes,
                        ),
                )
            }
        }
    }

    private fun currentTransferredBytes(): Long = trafficStatsReader.currentTransferredBytes()
}

private val Mode.startSenderName: String
    get() =
        when (this) {
            Mode.VPN -> Sender.VPN.senderName
            Mode.Proxy -> Sender.Proxy.senderName
        }

internal class ConnectionRuntimeStateReducer(
    private val state: MutableStateFlow<ConnectionRuntimeState>,
) {
    val value: ConnectionRuntimeState
        get() = state.value

    fun update(reducer: (ConnectionRuntimeState) -> ConnectionRuntimeState) {
        state.update(reducer)
    }
}

private data class FailureFeedbackIdentity(
    val authority: PauseAuthorityRef,
    val commandId: String,
)

private suspend fun ServiceController.failureFeedbackIdentity(): FailureFeedbackIdentity? {
    val snapshot =
        try {
            captureRuntimeSnapshot()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    currentCoroutineContext().ensureActive()
    // Terminated starts retain their command ID, but no longer retain desiredMode.
    return snapshot?.takeIf { it.command?.origin == RuntimeCommandOrigin.UserStart }?.let {
        FailureFeedbackIdentity(it.reference, checkNotNull(it.command).commandId)
    }
}
