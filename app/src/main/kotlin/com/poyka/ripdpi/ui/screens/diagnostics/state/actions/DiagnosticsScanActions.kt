package com.poyka.ripdpi.ui.screens.diagnostics.state.actions

import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.DiagnosticsScanTargetOverrides
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanResolution
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanStartResult
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanStartRejectedException
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanStartRejectionReason
import com.poyka.ripdpi.diagnostics.model.scan.HiddenProbeConflictAction
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.ui.feature.connection.AutomaticProbingProfileId
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsEffect
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsProfileOptionUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsStrategyProbeProgressLaneUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.feature.diagnostics.model.DnsBaselineStatus
import com.poyka.ripdpi.ui.feature.diagnostics.model.DpiFailureClass
import com.poyka.ripdpi.ui.feature.diagnostics.model.HiddenProbeConflictDialogState
import com.poyka.ripdpi.ui.feature.diagnostics.model.QueuedManualScanRequest
import com.poyka.ripdpi.ui.feature.diagnostics.model.ScanLifecycleState
import com.poyka.ripdpi.ui.feature.diagnostics.model.SensitiveProfileConsentDialogState
import com.poyka.ripdpi.ui.feature.diagnostics.model.StrategyCandidateTimelineEntryUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.isFullAudit
import com.poyka.ripdpi.ui.feature.diagnostics.model.isRawPathOnly
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

internal class DiagnosticsScanActions(
    private val mutations: DiagnosticsMutationRunner,
    private val scanLifecycle: MutableStateFlow<ScanLifecycleState>,
    private val stringResolver: StringResolver,
    private val loadSessionDetail: suspend (sessionId: String, showSensitiveDetails: Boolean) -> Unit,
) {
    private val completionTracker = DiagnosticsScanCompletionTracker()

    // Set on the main thread before the start coroutine runs: activeScanProgress turns non-null only deep
    // inside startScan, so a second tap in that window would pass the progress check.
    private var manualStartInFlight = false

    fun initialize() {
        observeScanCompletion()
        observeCompletedProbes()
        observeBaselineSignals()
        observeStrategyCandidates()
        observePendingAuditSession()
        observeQueuedHiddenProbe()
    }

    private fun observeScanCompletion() {
        mutations.launch {
            var prevProgress: com.poyka.ripdpi.diagnostics.model.ScanProgress? = null
            combine(
                diagnosticsTimelineSource.activeScanProgress,
                diagnosticsTimelineSource.sessions,
            ) { progress, sessions -> progress to sessions }.collect { (progress, sessions) ->
                val completedSession =
                    completionTracker.observe(progress, sessions, diagnosticsScanController.hasActiveHomeRun())
                if (progress != null && progress.sessionId != prevProgress?.sessionId) {
                    val runningSession = sessions.firstOrNull { it.id == progress.sessionId }
                    scanLifecycle.update {
                        it.copy(
                            scanStartedAt =
                                runningSession?.startedAt
                                    ?: it.scanStartedAt?.takeIf { prevProgress == null }
                                    ?: System.currentTimeMillis(),
                            activeScanPathMode =
                                runningSession?.pathMode?.let { path ->
                                    ScanPathMode.entries.firstOrNull { mode ->
                                        mode.name ==
                                            path
                                    }
                                }
                                    ?: it.activeScanPathMode,
                            accumulatedProbes = persistentListOf(),
                            accumulatedStrategyCandidates = persistentListOf(),
                            dnsBaselineStatus = null,
                            dpiFailureClass = null,
                        )
                    }
                } else if (progress == null) {
                    scanLifecycle.update {
                        it.copy(
                            scanStartedAt = null,
                            activeScanPathMode = null,
                            activeScanKind = null,
                            accumulatedProbes = persistentListOf(),
                            accumulatedStrategyCandidates = persistentListOf(),
                            dnsBaselineStatus = null,
                            dpiFailureClass = null,
                        )
                    }
                }
                completedSession?.let { session ->
                    val scan = currentUiState().scan
                    val completedScan =
                        scan.copy(
                            latestSession = uiStateFactory.toSessionRow(session),
                            resolverRecommendation =
                                scan.resolverRecommendation.takeIf {
                                    scan.latestSession?.id ==
                                        session.id
                                },
                        )
                    emit(buildScanCompletionEffect(completedScan, stringResolver))
                }
                prevProgress = progress
            }
        }
    }

    private fun observeCompletedProbes() {
        mutations.launch {
            diagnosticsTimelineSource.activeScanProgress.collect { progress ->
                val target = progress?.latestProbeTarget ?: return@collect
                val outcome = progress.latestProbeOutcome ?: return@collect
                val existing = scanLifecycle.value.accumulatedProbes
                if (existing.lastOrNull()?.target == target &&
                    existing.lastOrNull()?.outcome == outcome
                ) {
                    return@collect
                }
                scanLifecycle.update {
                    it.copy(
                        accumulatedProbes =
                            (
                                it.accumulatedProbes +
                                    uiStateFactory.toCompletedProbeUiModel(
                                        phase = progress.phase,
                                        target = target,
                                        outcome = outcome,
                                        pathMode = it.activeScanPathMode ?: ScanPathMode.RAW_PATH,
                                        scanKind = it.activeScanKind ?: ScanKind.CONNECTIVITY,
                                    )
                            ).toImmutableList(),
                    )
                }
            }
        }
    }

    private fun observeBaselineSignals() {
        mutations.launch {
            diagnosticsTimelineSource.activeScanProgress.collect { progress ->
                if (progress == null) return@collect
                val target = progress.latestProbeTarget ?: return@collect
                if (target == "dns_baseline" && scanLifecycle.value.dnsBaselineStatus == null) {
                    val outcome = progress.latestProbeOutcome
                    scanLifecycle.update {
                        it.copy(
                            dnsBaselineStatus = dnsBaselineStatusForOutcome(outcome),
                        )
                    }
                } else if (target == "baseline_failure_class" && scanLifecycle.value.dpiFailureClass == null) {
                    val outcome = progress.latestProbeOutcome
                    scanLifecycle.update {
                        it.copy(dpiFailureClass = parseDpiFailureClass(outcome))
                    }
                } else if (scanLifecycle.value.dnsBaselineStatus == null &&
                    progress.strategyProbeProgress != null
                ) {
                    // First TCP/QUIC candidate started without a dns_baseline event,
                    // which means the baseline runner returned None (no tampering).
                    scanLifecycle.update { it.copy(dnsBaselineStatus = DnsBaselineStatus.CLEAN) }
                }
            }
        }
    }

    private fun observeStrategyCandidates() {
        mutations.launch {
            diagnosticsTimelineSource.activeScanProgress.collect { progress ->
                val strategyProgress = progress?.strategyProbeProgress ?: return@collect
                val outcome = progress.latestProbeOutcome ?: return@collect
                val target = progress.latestProbeTarget ?: return@collect
                val existing = scanLifecycle.value.accumulatedStrategyCandidates
                if (existing.any { it.candidateId == strategyProgress.candidateId }) return@collect
                scanLifecycle.update {
                    it.copy(
                        accumulatedStrategyCandidates =
                            (
                                it.accumulatedStrategyCandidates +
                                    StrategyCandidateTimelineEntryUiModel(
                                        candidateId = strategyProgress.candidateId,
                                        candidateLabel = strategyProgress.candidateLabel,
                                        lane =
                                            when (strategyProgress.lane) {
                                                com.poyka.ripdpi.diagnostics.model.StrategyProbeProgressLane.TCP -> {
                                                    DiagnosticsStrategyProbeProgressLaneUiModel.TCP
                                                }

                                                com.poyka.ripdpi.diagnostics.model.StrategyProbeProgressLane.QUIC -> {
                                                    DiagnosticsStrategyProbeProgressLaneUiModel.QUIC
                                                }
                                            },
                                        outcome = outcome,
                                        tone = candidateTimelineTone(outcome),
                                        succeededTargets = strategyProgress.succeededTargets,
                                        totalTargets = strategyProgress.totalTargets,
                                    )
                            ).toImmutableList(),
                    )
                }
            }
        }
    }

    private fun observePendingAuditSession() {
        mutations.launch {
            val pendingAuditSessionId =
                scanLifecycle
                    .map { state -> state.pendingAutoOpenAuditSessionId }
                    .distinctUntilChanged()
            combine(
                diagnosticsTimelineSource.sessions,
                diagnosticsTimelineSource.activeScanProgress,
                pendingAuditSessionId,
            ) { sessions, progress, pendingSessionId ->
                Triple(sessions, progress, pendingSessionId)
            }.collect { (sessions, progress, pendingSessionId) ->
                if (pendingSessionId == null || progress != null) {
                    return@collect
                }
                val session =
                    sessions.firstOrNull { it.id == pendingSessionId && it.report != null }
                        ?: return@collect
                loadSessionDetail(session.id, false)
                scanLifecycle.update { state ->
                    if (state.pendingAutoOpenAuditSessionId == pendingSessionId) {
                        state.copy(pendingAutoOpenAuditSessionId = null)
                    } else {
                        state
                    }
                }
            }
        }
    }

    private fun observeQueuedHiddenProbe() {
        mutations.launch {
            var hadHiddenProbe = diagnosticsScanController.hiddenAutomaticProbeActive.value
            diagnosticsScanController.hiddenAutomaticProbeActive.collect { hiddenProbeActive ->
                val queuedRequest = scanLifecycle.value.queuedManualScanRequest
                if (!hiddenProbeActive && hadHiddenProbe && queuedRequest != null) {
                    scanLifecycle.update { state ->
                        if (state.queuedManualScanRequest?.requestId == queuedRequest.requestId) {
                            state.copy(queuedManualScanRequest = null)
                        } else {
                            state
                        }
                    }
                    resolveHiddenProbeConflict(
                        request = queuedRequest,
                        action = HiddenProbeConflictAction.WAIT,
                    )
                }
                hadHiddenProbe = hiddenProbeActive
            }
        }
    }

    /**
     * [strategyTest] runs the bundled strategy test instead of the selected profile. It works before the profile
     * list has loaded, and it leaves the user's selected profile as it is.
     */
    fun startRawScan(strategyTest: Boolean = false) {
        val scan = mutations.currentUiState().scan
        startManualScan(
            pathMode = ScanPathMode.RAW_PATH,
            selectedProfile =
                if (strategyTest) {
                    scan.profiles.firstOrNull { it.id == AutomaticProbingProfileId }
                } else {
                    scan.selectedProfile
                },
            strategyTest = strategyTest,
        )
    }

    fun startInPathScan() {
        startManualScan(
            pathMode = ScanPathMode.IN_PATH,
            selectedProfile = mutations.currentUiState().scan.selectedProfile,
        )
    }

    fun waitForHiddenProbeAndRun() {
        val dialogState = scanLifecycle.value.hiddenProbeConflictDialog ?: return
        val queuedRequest = dialogState.toQueuedManualScanRequest()
        mutations.launch {
            scanLifecycle.update {
                it.copy(hiddenProbeConflictDialog = null)
            }
            if (diagnosticsScanController.hiddenAutomaticProbeActive.value) {
                scanLifecycle.update {
                    it.copy(queuedManualScanRequest = queuedRequest)
                }
                emit(
                    DiagnosticsEffect.ScanQueued(
                        stringResolver.getString(
                            R.string.diagnostics_hidden_probe_wait_queued_format,
                            queuedRequest.profileName,
                        ),
                    ),
                )
            } else {
                resolveHiddenProbeConflict(
                    request = queuedRequest,
                    action = HiddenProbeConflictAction.WAIT,
                )
            }
        }
    }

    fun cancelHiddenProbeAndRun() {
        val dialogState = scanLifecycle.value.hiddenProbeConflictDialog ?: return
        mutations.launch {
            scanLifecycle.update {
                it.copy(
                    hiddenProbeConflictDialog = null,
                    queuedManualScanRequest = null,
                )
            }
            resolveHiddenProbeConflict(
                request = dialogState.toQueuedManualScanRequest(),
                action = HiddenProbeConflictAction.CANCEL_AND_RUN,
            )
        }
    }

    fun dismissHiddenProbeConflictDialog() {
        scanLifecycle.update {
            it.copy(hiddenProbeConflictDialog = null)
        }
    }

    fun confirmSensitiveProfileRun() {
        val dialogState = scanLifecycle.value.sensitiveProfileConsentDialog ?: return
        scanLifecycle.update { it.copy(sensitiveProfileConsentDialog = null) }
        val selectedProfile =
            mutations
                .currentUiState()
                .scan
                .profiles
                .firstOrNull { it.id == dialogState.profileId }
                ?: mutations.currentUiState().scan.selectedProfile
        startManualScan(
            pathMode = dialogState.pathMode,
            selectedProfile = selectedProfile,
            allowSensitiveProfileStart = true,
        )
    }

    fun dismissSensitiveProfileConsentDialog() {
        scanLifecycle.update {
            it.copy(sensitiveProfileConsentDialog = null)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    fun cancelScan() {
        mutations.launch {
            val sessionId = completionTracker.cancellationTarget(diagnosticsTimelineSource.activeScanProgress.value)
            if (!completionTracker.beginCancellation(sessionId)) return@launch
            scanLifecycle.update { it.copy(pendingAutoOpenAuditSessionId = null, sensitiveProfileConsentDialog = null) }
            try {
                diagnosticsScanController.cancelActiveScan()
                completionTracker.cancellationSucceeded(sessionId)
            } catch (error: CancellationException) {
                completionTracker.cancellationFailed(sessionId)
                throw error
            } catch (_: Throwable) {
                completionTracker.cancellationFailed(sessionId)
                emit(
                    DiagnosticsEffect.ScanStartFailed(
                        stringResolver.getString(R.string.diagnostics_error_cancel_failed),
                    ),
                )
            }
        }
    }

    fun keepResolverRecommendationForSession(sessionId: String?) {
        val targetSessionId =
            sessionId ?: mutations
                .currentUiState()
                .scan.latestSession
                ?.id ?: return
        mutations.launch {
            diagnosticsResolverActions.keepResolverRecommendationForSession(targetSessionId)
        }
    }

    fun saveResolverRecommendation(sessionId: String?) {
        val targetSessionId =
            sessionId ?: mutations
                .currentUiState()
                .scan.latestSession
                ?.id ?: return
        mutations.launch {
            if (!diagnosticsResolverActions.saveResolverRecommendation(targetSessionId)) return@launch
            emit(
                DiagnosticsEffect.ScanCompleted(
                    summary = stringResolver.getString(R.string.diagnostics_snackbar_dns_setting_saved),
                    tone = DiagnosticsTone.Positive,
                    actionLabel = stringResolver.getString(R.string.title_dns_settings),
                    action = DiagnosticsEffect.SnackbarAction.OpenDnsSettings,
                ),
            )
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun startManualScan(
        pathMode: ScanPathMode,
        selectedProfile: DiagnosticsProfileOptionUiModel?,
        allowSensitiveProfileStart: Boolean = false,
        strategyTest: Boolean = false,
    ) {
        if (manualStartInFlight || (selectedProfile?.isRawPathOnly == true && pathMode != ScanPathMode.RAW_PATH)) return
        val profileId = if (strategyTest) AutomaticProbingProfileId else selectedProfile?.id
        val command =
            mutations.prepareManualScan(
                scanLifecycle = scanLifecycle,
                pathMode = pathMode,
                profile = selectedProfile,
                allowSensitiveProfileStart = allowSensitiveProfileStart,
                fallbackKind = if (strategyTest) ScanKind.STRATEGY_PROBE else ScanKind.CONNECTIVITY,
            ) ?: return
        val request = command.request
        manualStartInFlight = true
        mutations.launch {
            if (diagnosticsScanController.hasActiveHomeRun() ||
                diagnosticsTimelineSource.activeScanProgress.value != null
            ) {
                manualStartInFlight = false
                return@launch
            }
            try {
                if (!strategyTest) profileId?.let { diagnosticsScanController.setActiveProfile(it) }
                when (
                    val result =
                        diagnosticsScanController.startScan(
                            pathMode = pathMode,
                            selectedProfileId = profileId,
                            allowSensitiveProfileStart = allowSensitiveProfileStart,
                            targetOverrides = command.targetOverrides,
                        )
                ) {
                    is DiagnosticsManualScanStartResult.Started -> {
                        handleStartedScan(
                            sessionId = result.sessionId,
                            request = request,
                            scanLifecycle = scanLifecycle,
                        )
                    }

                    is DiagnosticsManualScanStartResult.RequiresHiddenProbeResolution -> {
                        scanLifecycle.showHiddenProbeConflict(result)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                handleScanStartFailure(
                    error = error,
                    scanLifecycle = scanLifecycle,
                    stringResolver = stringResolver,
                )
            } finally {
                manualStartInFlight = false
            }
        }
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun DiagnosticsMutationRunner.resolveHiddenProbeConflict(
        request: QueuedManualScanRequest,
        action: HiddenProbeConflictAction,
    ) {
        try {
            when (val resolution = diagnosticsScanController.resolveHiddenProbeConflict(request.requestId, action)) {
                is DiagnosticsManualScanResolution.Started -> {
                    handleStartedScan(
                        sessionId = resolution.sessionId,
                        request = request.toManualScanUiRequest(),
                        scanLifecycle = scanLifecycle,
                    )
                }

                is DiagnosticsManualScanResolution.Failed -> {
                    scanLifecycle.update {
                        it.copy(
                            scanStartedAt = null,
                            activeScanPathMode = null,
                            activeScanKind = null,
                            pendingAutoOpenAuditSessionId = null,
                            accumulatedProbes = persistentListOf(),
                            sensitiveProfileConsentDialog = null,
                            queuedManualScanRequest = null,
                        )
                    }
                    emit(
                        DiagnosticsEffect.ScanStartFailed(
                            stringResolver.getString(R.string.diagnostics_hidden_probe_takeover_failed),
                        ),
                    )
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            scanLifecycle.update {
                it.copy(
                    scanStartedAt = null,
                    activeScanPathMode = null,
                    activeScanKind = null,
                    pendingAutoOpenAuditSessionId = null,
                    accumulatedProbes = persistentListOf(),
                    sensitiveProfileConsentDialog = null,
                    queuedManualScanRequest = null,
                )
            }
            emit(
                DiagnosticsEffect.ScanStartFailed(
                    stringResolver.getString(R.string.diagnostics_hidden_probe_takeover_failed),
                ),
            )
        }
    }
}

internal fun dnsBaselineStatusForOutcome(outcome: String?): DnsBaselineStatus =
    when (outcome) {
        "dns_tampering" -> DnsBaselineStatus.TAMPERED
        "dns_resolution_failure" -> DnsBaselineStatus.RESOLUTION_FAILED
        else -> DnsBaselineStatus.CLEAN
    }

private suspend fun DiagnosticsMutationRunner.handleStartedScan(
    sessionId: String,
    request: ManualScanUiRequest,
    scanLifecycle: MutableStateFlow<ScanLifecycleState>,
) {
    scanLifecycle.update {
        it.copy(
            scanStartedAt = System.currentTimeMillis(),
            activeScanPathMode = request.pathMode,
            activeScanKind = request.scanKind,
            pendingAutoOpenAuditSessionId = if (request.isFullAudit) sessionId else null,
            hiddenProbeConflictDialog = null,
            sensitiveProfileConsentDialog = null,
            queuedManualScanRequest = null,
        )
    }
}

private suspend fun DiagnosticsMutationRunner.handleScanStartFailure(
    error: Throwable,
    scanLifecycle: MutableStateFlow<ScanLifecycleState>,
    stringResolver: StringResolver,
) {
    // A start rejected because a scan already runs must not wipe that scan's lifecycle state.
    val rejectedForActiveScan =
        (error as? DiagnosticsScanStartRejectedException)?.reason ==
            DiagnosticsScanStartRejectionReason.ScanAlreadyActive
    if (!rejectedForActiveScan) {
        scanLifecycle.update {
            it.copy(
                scanStartedAt = null,
                activeScanPathMode = null,
                activeScanKind = null,
                pendingAutoOpenAuditSessionId = null,
                accumulatedProbes = persistentListOf(),
                hiddenProbeConflictDialog = null,
                sensitiveProfileConsentDialog = null,
                queuedManualScanRequest = null,
            )
        }
    }
    if (error is com.poyka.ripdpi.data.status.LocalNetworkAccessRequiredException) {
        emit(
            DiagnosticsEffect.ScanStartFailed(
                message = stringResolver.getString(R.string.permissions_local_network_needed),
                actionLabel = stringResolver.getString(R.string.settings_permission_action_allow),
                action = DiagnosticsEffect.SnackbarAction.RequestLocalNetwork,
            ),
        )
        return
    }
    emit(
        DiagnosticsEffect.ScanStartFailed(
            message =
                when (val reason = (error as? DiagnosticsScanStartRejectedException)?.reason) {
                    is DiagnosticsScanStartRejectionReason.InPathUnavailable -> {
                        stringResolver.getString(reason.reason.inPathFailureMessageResource())
                    }

                    DiagnosticsScanStartRejectionReason.HiddenAutomaticProbeRunning -> {
                        stringResolver.getString(R.string.diagnostics_error_hidden_probe_running)
                    }

                    DiagnosticsScanStartRejectionReason.SensitiveProfileConsentRequired -> {
                        stringResolver.getString(R.string.diagnostics_error_sensitive_profile_consent_required)
                    }

                    DiagnosticsScanStartRejectionReason.BlockedByLegalSafetyPolicy -> {
                        stringResolver.getString(R.string.diagnostics_error_profile_blocked_by_policy)
                    }

                    else -> {
                        stringResolver.getString(R.string.diagnostics_error_start_failed)
                    }
                },
        ),
    )
}

private data class ManualScanUiRequest(
    val profileName: String,
    val pathMode: ScanPathMode,
    val scanKind: ScanKind,
    val isFullAudit: Boolean,
)

private fun HiddenProbeConflictDialogState.toQueuedManualScanRequest(): QueuedManualScanRequest =
    QueuedManualScanRequest(
        requestId = requestId,
        profileName = profileName,
        pathMode = pathMode,
        scanKind = scanKind,
        isFullAudit = isFullAudit,
    )

private fun QueuedManualScanRequest.toManualScanUiRequest(): ManualScanUiRequest =
    ManualScanUiRequest(
        profileName = profileName,
        pathMode = pathMode,
        scanKind = scanKind,
        isFullAudit = isFullAudit,
    )

private fun candidateTimelineTone(outcome: String): DiagnosticsTone =
    when {
        outcome.equals("success", ignoreCase = true) -> DiagnosticsTone.Positive

        outcome.equals("partial", ignoreCase = true) -> DiagnosticsTone.Warning

        outcome.equals("skipped", ignoreCase = true) ||
            outcome.equals("not_applicable", ignoreCase = true) -> DiagnosticsTone.Neutral

        else -> DiagnosticsTone.Negative
    }

private fun parseDpiFailureClass(outcome: String?): DpiFailureClass =
    when (outcome) {
        "tcp_reset" -> DpiFailureClass.TCP_RESET
        "silent_drop" -> DpiFailureClass.SILENT_DROP
        "tls_alert" -> DpiFailureClass.TLS_ALERT
        "http_blockpage" -> DpiFailureClass.HTTP_BLOCKPAGE
        "quic_breakage" -> DpiFailureClass.QUIC_BREAKAGE
        "tls_handshake_failure" -> DpiFailureClass.TLS_HANDSHAKE_FAILURE
        "connection_freeze" -> DpiFailureClass.CONNECTION_FREEZE
        "redirect" -> DpiFailureClass.REDIRECT
        else -> DpiFailureClass.OTHER
    }

private fun requestSensitiveProfileConsent(
    scanLifecycle: MutableStateFlow<ScanLifecycleState>,
    profileId: String,
    request: ManualScanUiRequest,
) {
    scanLifecycle.update {
        it.copy(
            hiddenProbeConflictDialog = null,
            queuedManualScanRequest = null,
            sensitiveProfileConsentDialog =
                SensitiveProfileConsentDialogState(
                    profileId = profileId,
                    profileName = request.profileName,
                    pathMode = request.pathMode,
                    scanKind = request.scanKind,
                    isFullAudit = request.isFullAudit,
                ),
        )
    }
}

private data class PreparedManualScan(
    val request: ManualScanUiRequest,
    val targetOverrides: DiagnosticsScanTargetOverrides?,
)

private fun DiagnosticsMutationRunner.prepareManualScan(
    scanLifecycle: MutableStateFlow<ScanLifecycleState>,
    pathMode: ScanPathMode,
    profile: DiagnosticsProfileOptionUiModel?,
    allowSensitiveProfileStart: Boolean,
    fallbackKind: ScanKind,
): PreparedManualScan? {
    val targets = currentUiState().scan.manualScanTargets(profile?.id)
    if (targets == null || diagnosticsScanController.hasActiveHomeRun() ||
        diagnosticsTimelineSource.activeScanProgress.value != null
    ) {
        return null
    }
    val request =
        ManualScanUiRequest(
            profileName = profile?.name ?: "Scan",
            pathMode = pathMode,
            scanKind = profile?.kind ?: fallbackKind,
            isFullAudit = profile?.isFullAudit == true,
        )
    return if (profile?.requiresExplicitConsent == true && !allowSensitiveProfileStart) {
        requestSensitiveProfileConsent(scanLifecycle, profile.id, request)
        null
    } else {
        PreparedManualScan(request, targets.overrides)
    }
}

private fun MutableStateFlow<ScanLifecycleState>.showHiddenProbeConflict(
    result: DiagnosticsManualScanStartResult.RequiresHiddenProbeResolution,
) {
    update {
        it.copy(
            scanStartedAt = null,
            activeScanPathMode = null,
            activeScanKind = null,
            pendingAutoOpenAuditSessionId = null,
            accumulatedProbes = persistentListOf(),
            hiddenProbeConflictDialog =
                HiddenProbeConflictDialogState(
                    requestId = result.requestId,
                    profileName = result.profileName,
                    pathMode = result.pathMode,
                    scanKind = result.scanKind,
                    isFullAudit = result.isFullAudit,
                ),
            sensitiveProfileConsentDialog = null,
            queuedManualScanRequest = null,
        )
    }
}
