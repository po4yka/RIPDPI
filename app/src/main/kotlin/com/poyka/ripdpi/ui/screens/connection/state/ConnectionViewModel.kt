package com.poyka.ripdpi.ui.screens.connection.state

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.platform.AppClock
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.ui.components.foundation.bufferForUiLifecycle
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionEditorExitDecision
import com.poyka.ripdpi.ui.feature.connection.ConnectionEditorHydrationFailureHandler
import com.poyka.ripdpi.ui.feature.connection.ConnectionEditorSession
import com.poyka.ripdpi.ui.feature.connection.ConnectionEffect
import com.poyka.ripdpi.ui.feature.connection.ConnectionPresetKind
import com.poyka.ripdpi.ui.feature.connection.ConnectionStrategyLaneActions
import com.poyka.ripdpi.ui.feature.connection.ConnectionStrategyLanesSource
import com.poyka.ripdpi.ui.feature.connection.ConnectionUiState
import com.poyka.ripdpi.ui.feature.connection.CustomPresetId
import com.poyka.ripdpi.ui.feature.connection.StrategyLanesStopTimeoutMillis
import com.poyka.ripdpi.ui.feature.connection.relay.applyConfigDraft
import com.poyka.ripdpi.ui.feature.connection.relay.applyRelayDraftEdit
import com.poyka.ripdpi.ui.feature.connection.relay.applyRelayPresetDefinition
import com.poyka.ripdpi.ui.feature.connection.runtime.message
import com.poyka.ripdpi.ui.feature.connection.toConfigDraft
import com.poyka.ripdpi.ui.feature.connection.updateDraftForSession
import com.poyka.ripdpi.ui.screens.connection.relay.kinds.ConnectionNaiveProfileCheckRunner
import com.poyka.ripdpi.ui.screens.connection.relay.masque.ConnectionMasqueCredentialImportRunner
import com.poyka.ripdpi.ui.screens.connection.relay.masque.ConnectionMasqueImportController
import com.poyka.ripdpi.ui.screens.connection.relay.masque.ConnectionMasqueImportGenerationTracker
import com.poyka.ripdpi.ui.screens.connection.relay.masque.ConnectionMasqueImportSessionCoordinator
import com.poyka.ripdpi.ui.screens.connection.relay.masque.persistConfigMasqueImportState
import com.poyka.ripdpi.ui.screens.connection.relay.masque.restoreConfigMasqueImportState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject

@HiltViewModel
class ConnectionViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        private val dependencies: ConnectionViewModelDependencies,
        importDependencies: ConnectionImportDependencies,
        private val stringResolver: StringResolver,
        strategyLanesSource: ConnectionStrategyLanesSource,
        private val pathMemory: ConnectionPathMemory,
        clock: AppClock,
    ) : ViewModel() {
        private val appSettingsRepository = dependencies.appSettingsRepository
        private val relayArtifacts = dependencies.relayArtifacts
        private val relayPresetCatalog = dependencies.relayPresetCatalog
        private val networkSnapshotProvider = dependencies.networkSnapshotProvider
        private val serviceStateStore = dependencies.serviceStateStore
        private val latestDirectModeOutcomeStore = dependencies.latestDirectModeOutcomeStore
        private val capabilityObserver = dependencies.capabilityObserver
        private val dispatchers = dependencies.dispatchers
        private val editorDraftStore = dependencies.editorDraftStore
        private val xrayNativeProviderSelection = dependencies.xrayNativeProviderSelection
        private val masqueClientCredentialImporter = importDependencies.masqueClientCredentialImporter
        private val masquePrivacyPassAvailability = importDependencies.masquePrivacyPassAvailability
        private val log = Logger.withTag(LogTags.UI)
        private val editorSession = MutableStateFlow(ConnectionEditorSession())
        internal val masqueImports =
            ConnectionMasqueImportController(
                importCertificateChain = ::importRelayMasqueCertificateChain,
                importPrivateKey = ::importRelayMasquePrivateKey,
                importPkcs12 = ::importRelayMasquePkcs12,
                initialState = restoreConfigMasqueImportState(savedStateHandle),
                onStateChanged = { state -> persistConfigMasqueImportState(savedStateHandle, state) },
            )
        internal val masqueImportState = masqueImports.state
        internal val editorHydrationFailures = ConnectionEditorHydrationFailureHandler(editorSession)
        private val editorSessionIds = AtomicLong()
        private val invalidatedEditorRecoverySessionIds =
            readInvalidatedConfigEditorRecoverySessionIds(savedStateHandle)
        private val editorRecoverySessionId =
            MutableStateFlow(
                savedStateHandle
                    .get<String>(ConnectionEditorRecoverySessionIdSavedStateKey)
                    ?.takeIf(::isValidConfigEditorRecoverySessionId)
                    ?.takeUnless(invalidatedEditorRecoverySessionIds::contains)
                    ?: newConfigEditorRecoverySessionId().also {
                        savedStateHandle[ConnectionEditorRecoverySessionIdSavedStateKey] = it
                    },
            )
        private val editorRecoveryReady = MutableStateFlow(false)
        private val editorRecoveryPending = MutableStateFlow(false)
        private val editorRecoveryPersistenceError = MutableStateFlow(false)
        private val editorRecoveryStoreLock = Mutex()
        private var editorRecoveryRestoreFailed = false
        private var pendingEditorStartPresetId: String? = null
        private val updateEditorRecoverySessionId: (String) -> Unit = { value ->
            savedStateHandle[ConnectionEditorRecoverySessionIdSavedStateKey] = value
        }
        private val rememberInvalidatedEditorRecoverySessionId =
            configEditorRecoverySessionRecorder(savedStateHandle)
        private val activeSaveRequest = MutableStateFlow<ConnectionSaveRequest?>(null)
        private val activeSaveJob = AtomicReference<Job?>()
        private val editorOperationLock = Any()
        private val masqueImportGenerations = ConnectionMasqueImportGenerationTracker()
        private val supportsMasquePrivacyPass = masquePrivacyPassAvailability.isAvailable()
        private val masquePrivacyPassBuildStatus = masquePrivacyPassAvailability.buildStatus()
        private val uiStateFactory =
            ConnectionUiStateFactory(
                dependencies = dependencies,
                supportsMasquePrivacyPass = supportsMasquePrivacyPass,
                masquePrivacyPassBuildStatus = masquePrivacyPassBuildStatus,
            )

        private val _effects =
            MutableSharedFlow<ConnectionEffect>(
                extraBufferCapacity = 1,
                onBufferOverflow = BufferOverflow.DROP_OLDEST,
            )
        internal val laneActions =
            ConnectionStrategyLaneActions(
                source = strategyLanesSource,
                scope = viewModelScope,
                emit = _effects::emit,
                applyFailed = { stringResolver.getString(R.string.runtime_config_failed) },
            )
        internal val naiveProfileCheck =
            ConnectionNaiveProfileCheckRunner(
                viewModelScope,
                importDependencies.naiveProxyProfileCheck,
                _effects,
                stringResolver,
                clock,
            )
        private val snapshotRefreshes = MutableStateFlow(0)
        internal val relayProfileSelector =
            ConnectionRelayProfileSelector(
                dependencies = dependencies,
                scope = dependencies.applicationScope,
                stringResolver = stringResolver,
                effects = _effects,
                log = log,
                activeSaveJob = activeSaveJob::get,
                suppressSaveSuccess = { suppressActiveConfigSaveSuccess(editorSession, activeSaveRequest) },
                onProviderChanged = ::refreshPersistedSnapshot,
            )
        private val rotateEditorRecoverySession =
            configEditorRecoveryRotator(
                previousSessionId = { editorRecoverySessionId.value },
                recoveryPending = editorRecoveryPending,
                recoveryReady = editorRecoveryReady,
                persistenceError = editorRecoveryPersistenceError,
                storeLock = editorRecoveryStoreLock,
                store = editorDraftStore,
                onInvalidationFailure = { failure ->
                    log.e(failure) { "Failed to invalidate mode editor recovery" }
                    _effects.emit(ConnectionEffect.Message(stringResolver.getString(R.string.update_error_unknown)))
                },
                onInvalidated = rememberInvalidatedEditorRecoverySessionId,
                onRotationSucceeded = {
                    editorRecoveryRestoreFailed = false
                    pendingEditorStartPresetId = null
                },
                newSessionId = ::newConfigEditorRecoverySessionId,
                updateSessionId = { next ->
                    updateEditorRecoverySessionId(next)
                    editorRecoverySessionId.value = next
                },
            )
        private val rotateEditorRecoverySessionAndClearMasqueState =
            clearingConfigEditorRecoveryRotator(rotateEditorRecoverySession, masqueImports::clear)
        private val masqueImportSessionCoordinator =
            ConnectionMasqueImportSessionCoordinator(
                editorSession = editorSession,
                operationLock = editorOperationLock,
                generations = masqueImportGenerations,
                log = log,
                effects = _effects,
                stringResolver = stringResolver,
            )
        private val editorState =
            configEditorStateFlow(
                editorSession = editorSession,
                activeSaveRequest = activeSaveRequest,
                importOperations = masqueImportSessionCoordinator.inFlightOperations,
                recoveryPending = editorRecoveryPending,
                recoveryPersistenceError = editorRecoveryPersistenceError,
            )
        private val masqueCredentialImportRunner =
            ConnectionMasqueCredentialImportRunner(
                scope = viewModelScope,
                importer = masqueClientCredentialImporter,
                beginOperation = masqueImportSessionCoordinator::begin,
                applyDraft = masqueImportSessionCoordinator::updateDraft,
                reportFailure = masqueImportSessionCoordinator::reportFailure,
                finishOperation = masqueImportSessionCoordinator::finish,
            )
        val effects = _effects.bufferForUiLifecycle(viewModelScope)

        init {
            observeConfigCapabilityEvidence(
                scope = viewModelScope,
                appSettingsRepository = appSettingsRepository,
                serviceStateStore = serviceStateStore,
                capabilityObserver = capabilityObserver,
            )
        }

        private val persistedSnapshots =
            configPersistedSnapshots(
                appSettingsRepository = appSettingsRepository,
                relayPresetCatalog = relayPresetCatalog,
                relayArtifacts = relayArtifacts,
                externalProviders = dependencies.externalProviders,
                refreshes = snapshotRefreshes,
                ioDispatcher = dispatchers.io,
            )

        private val runtimeSnapshots =
            configRuntimeSnapshots(
                serviceStateStore = serviceStateStore,
                latestDirectModeOutcomeStore = latestDirectModeOutcomeStore,
                networkSnapshotProvider = networkSnapshotProvider,
                capabilityObserver = capabilityObserver,
                ioDispatcher = dispatchers.io,
            )

        val uiState: StateFlow<ConnectionUiState> =
            configUiStateFlow(
                scope = viewModelScope,
                persistedSnapshots = persistedSnapshots,
                editorState = editorState,
                serviceTelemetry = serviceStateStore.telemetry,
                runtimeSnapshots = runtimeSnapshots,
                factory = uiStateFactory,
                reconnectState = dependencies.reconnectCoordinator.reconnectState,
                activeExit = dependencies.externalProviders.activeExit,
                serverNames = dependencies.externalProviders.serverNames,
                strategyLanes =
                    strategyLanesSource
                        .observe()
                        // The screen must not fail with the history query. The read starts again with the
                        // next subscription, so the lanes come back then.
                        .catch { failure ->
                            log.e(failure) { "Failed to read the last strategy test" }
                            emit(null)
                        }
                        // Its own state: the screen does not wait for the query, and a return to the screen
                        // shows the last lanes at once, not an empty step.
                        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(StrategyLanesStopTimeoutMillis), null),
            )

        init {
            viewModelScope.launch {
                editorSession.collect { session ->
                    if (session.presetId != null && !session.hydrationPending && !session.savePending) {
                        masqueImports.rebindPendingSession(session.sessionId, editorRecoverySessionId.value)
                    }
                }
            }
            observeConfigEditorDraftRecovery(
                scope = viewModelScope,
                editorSession = editorSession,
                recoverySessionId = editorRecoverySessionId,
                recoveryReady = editorRecoveryReady,
                persistenceError = editorRecoveryPersistenceError,
                storeLock = editorRecoveryStoreLock,
                store = editorDraftStore,
                log = log,
            )
            restoreEditorDraft()
        }

        fun selectMode(mode: Mode) {
            activeSaveJob.get()?.let { saveJob ->
                suppressActiveConfigSaveSuccess(editorSession, activeSaveRequest)
                viewModelScope.launch {
                    saveJob.join()
                    selectMode(mode)
                }
                return
            }
            if (relayProfileSelector.rejectWhileReconnecting()) return
            editorSession.update { current ->
                current.copy(draft = current.draft?.copy(mode = mode))
            }

            viewModelScope.launch {
                val changed = appSettingsRepository.snapshot().ripdpiMode != mode.preferenceValue
                if (mode == Mode.Proxy) {
                    xrayNativeProviderSelection.selectNativeMode(
                        com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.SavedEdit,
                        mode,
                    )
                } else {
                    appSettingsRepository.update { setRipdpiMode(mode.preferenceValue) }
                }
                if (changed) dependencies.applicationScope.launch { relayProfileSelector.applySavedSettings() }
            }
        }

        fun selectPreset(presetId: String) {
            val saveJob = activeSaveJob.get()
            if (saveJob != null) {
                suppressActiveConfigSaveSuccess(editorSession, activeSaveRequest)
                viewModelScope.launch {
                    saveJob.join()
                    selectPreset(presetId)
                }
            } else {
                val preset = uiState.value.presets.firstOrNull { it.id == presetId }
                when (preset?.kind) {
                    ConnectionPresetKind.Custom -> {
                        startEditingPreset(presetId)
                    }

                    null -> {
                    }

                    else -> {
                        if (relayProfileSelector.rejectWhileReconnecting()) return
                        val expectedSession = editorSession.value
                        viewModelScope.launch {
                            appSettingsRepository.update {
                                applyConfigDraft(preset.draft)
                            }
                            if (editorSession.value == expectedSession) {
                                rotateEditorRecoverySessionAndClearMasqueState {
                                    editorSession.compareAndSet(expectedSession, ConnectionEditorSession())
                                }
                            }
                            dependencies.applicationScope.launch { relayProfileSelector.applySavedSettings() }
                        }
                    }
                }
            }
        }

        fun startEditingPreset(presetId: String = CustomPresetId) {
            val saveJob = activeSaveJob.get()
            when {
                saveJob != null -> {
                    suppressActiveConfigSaveSuccess(editorSession, activeSaveRequest)
                    viewModelScope.launch {
                        saveJob.join()
                        startEditingPreset(presetId)
                    }
                }

                editorRecoveryPending.value -> {
                    pendingEditorStartPresetId = presetId
                }

                editorRecoveryRestoreFailed -> {
                    pendingEditorStartPresetId = presetId
                    restoreEditorDraft()
                }

                else -> {
                    val preset = uiState.value.presets.firstOrNull { it.id == presetId }
                    val draft = preset?.draft ?: uiState.value.draft
                    val sessionId = editorSessionIds.incrementAndGet()
                    val session =
                        ConnectionEditorSession(
                            sessionId = sessionId,
                            presetId = presetId,
                            draft = draft,
                            hydrationPending = true,
                        )
                    editorSession.value = session
                    launchConfigEditorHydration(
                        scope = viewModelScope,
                        session = session,
                        editorSession = editorSession,
                        relayArtifacts = relayArtifacts,
                        masqueImports = masqueImports,
                        editorRecoverySessionId = editorRecoverySessionId,
                        log = log,
                        effects = _effects,
                    )
                }
            }
        }

        internal var browsingRelay: Boolean
            get() = pathMemory.browsingRelay
            set(value) {
                pathMemory.browsingRelay = value
            }

        /** The active Xray and AmneziaWG selections live outside settings, so another screen can change them. */
        fun refreshPersistedSnapshot() {
            snapshotRefreshes.update { it + 1 }
        }

        fun updateDraft(
            expectedSessionId: Long? = null,
            transform: ConnectionDraft.() -> ConnectionDraft,
        ): Boolean {
            if (expectedSessionId != null) {
                return editorSession.updateDraftForSession(expectedSessionId, transform)
            }
            editorSession.update { current ->
                when {
                    current.hydrationPending -> {
                        current
                    }

                    current.presetId != null -> {
                        current.withEditedDraft(requireNotNull(current.draft).applyRelayDraftEdit(transform))
                    }

                    else -> {
                        val baseDraft = uiState.value.draft
                        ConnectionEditorSession(
                            sessionId = editorSessionIds.incrementAndGet(),
                            presetId = CustomPresetId,
                            baselineDraft = baseDraft,
                            draft = baseDraft.applyRelayDraftEdit(transform),
                            draftRevision = 1L,
                        )
                    }
                }
            }
            return true
        }

        fun applyRelayPreset(presetId: String) {
            val preset = relayPresetCatalog.find(presetId) ?: return
            updateDraft {
                applyRelayPresetDefinition(preset)
            }
        }

        fun updateChainDsl(value: String) {
            updateDraft { withChainDsl(value) }
        }

        fun updateRelayMasqueCertificateChain(value: String) {
            synchronized(editorOperationLock) {
                masqueImportGenerations.invalidateCertificate()
                updateDraft { copy(relayMasqueClientCertificateChainPem = value) }
            }
        }

        fun updateRelayMasquePrivateKey(value: String) {
            synchronized(editorOperationLock) {
                masqueImportGenerations.invalidatePrivateKey()
                updateDraft { copy(relayMasqueClientPrivateKeyPem = value) }
            }
        }

        suspend fun cancelEditing(): Boolean {
            val canCancel =
                synchronized(editorOperationLock) {
                    if (
                        editorRecoveryPending.value ||
                        activeSaveRequest.value != null ||
                        activeSaveJob.get() != null
                    ) {
                        false
                    } else {
                        true
                    }
                }
            val expectedSession = editorSession.value
            return canCancel &&
                rotateEditorRecoverySessionAndClearMasqueState {
                    editorSession.compareAndSet(expectedSession, ConnectionEditorSession())
                }
        }

        internal suspend fun requestEditorExit(): ConnectionEditorExitDecision {
            val decision =
                synchronized(editorOperationLock) {
                    when {
                        editorRecoveryPending.value -> {
                            ConnectionEditorExitDecision.Blocked
                        }

                        activeSaveRequest.value != null || activeSaveJob.get() != null -> {
                            ConnectionEditorExitDecision.Blocked
                        }

                        editorSession.value.isDirty -> {
                            ConnectionEditorExitDecision.ConfirmDiscard
                        }

                        else -> {
                            ConnectionEditorExitDecision.Exit
                        }
                    }
                }
            if (decision != ConnectionEditorExitDecision.Exit) return decision
            val expectedSession = editorSession.value
            return if (
                rotateEditorRecoverySessionAndClearMasqueState {
                    editorSession.compareAndSet(expectedSession, ConnectionEditorSession())
                }
            ) {
                ConnectionEditorExitDecision.Exit
            } else {
                ConnectionEditorExitDecision.Blocked
            }
        }

        internal val currentEditorSessionId: Long?
            get() =
                editorSession.value
                    .takeIf { current -> current.presetId != null && !current.hydrationPending }
                    ?.sessionId

        internal val currentEditorRecoveryOwnerId: String
            get() = editorRecoverySessionId.value

        fun importRelayMasqueCertificateChain(
            uri: Uri,
            expectedSessionId: Long,
        ) = masqueCredentialImportRunner.importCertificateChain(uri, expectedSessionId)

        fun importRelayMasquePrivateKey(
            uri: Uri,
            expectedSessionId: Long,
        ) = masqueCredentialImportRunner.importPrivateKey(uri, expectedSessionId)

        fun importRelayMasquePkcs12(
            uri: Uri,
            password: String?,
            expectedSessionId: Long,
        ) = masqueCredentialImportRunner.importPkcs12(uri, password, expectedSessionId)

        fun saveDraft() {
            val pendingSave =
                synchronized(editorOperationLock) {
                    if (masqueImportSessionCoordinator.hasInFlightImport(editorSession.value.sessionId)) {
                        null
                    } else {
                        beginConfigSave(
                            editorSession = editorSession,
                            activeSaveRequest = activeSaveRequest,
                            fallbackDraft = uiState.value.draft,
                        )?.let { request ->
                            val job =
                                viewModelScope.launch(start = CoroutineStart.LAZY) {
                                    saveDraft(request)
                                }
                            if (activeSaveJob.compareAndSet(null, job)) {
                                job to request
                            } else {
                                activeSaveRequest.compareAndSet(request, null)
                                null
                            }
                        }
                    }
                } ?: return
            val (saveJob, request) = pendingSave
            saveJob.invokeOnCompletion {
                synchronized(editorOperationLock) {
                    activeSaveJob.compareAndSet(saveJob, null)
                    activeSaveRequest.compareAndSet(request, null)
                }
            }
            saveJob.start()
        }

        private suspend fun saveDraft(request: ConnectionSaveRequest) {
            val save =
                runCatching {
                    persistConfigSaveRequest(
                        request = request,
                        dependencies = dependencies,
                        supportsMasquePrivacyPass = supportsMasquePrivacyPass,
                        editorSession = editorSession,
                        onReconnectFailure = { result ->
                            _effects.tryEmit(ConnectionEffect.Message(result.reason.message(stringResolver)))
                        },
                        onUnsupportedVpnDns = {
                            _effects.tryEmit(
                                ConnectionEffect.Message(stringResolver.getString(R.string.dns_custom_doq_unavailable)),
                            )
                        },
                        onApplyFailure = {
                            _effects.tryEmit(
                                ConnectionEffect.Message(stringResolver.getString(R.string.update_error_unknown)),
                            )
                        },
                    )
                }
            val error = save.exceptionOrNull()
            if (error is CancellationException) {
                clearConfigSavePending(editorSession, request)
                throw error
            } else if (error != null) {
                if (clearConfigSavePending(editorSession, request)) {
                    log.e(error) { "Failed to save mode editor draft" }
                    _effects.emit(ConnectionEffect.Message(stringResolver.getString(R.string.update_error_unknown)))
                }
            } else {
                when (val outcome = save.getOrThrow()) {
                    ConnectionSaveOutcome.ValidationFailed -> {
                        if (clearConfigSavePending(editorSession, request)) {
                            _effects.emit(ConnectionEffect.ValidationFailed)
                        }
                    }

                    is ConnectionSaveOutcome.Saved -> {
                        finishSuccessfulConfigSave(
                            editorSession = editorSession,
                            request = request,
                            savedDraft = outcome.draft,
                            rotateRecoverySession = rotateEditorRecoverySessionAndClearMasqueState,
                            notifySuccess = { _effects.emit(ConnectionEffect.SaveSuccess) },
                        )
                    }

                    ConnectionSaveOutcome.Stale -> {
                    }
                }
            }
        }

        fun resetToDefaults() {
            activeSaveJob.get()?.let { saveJob ->
                suppressActiveConfigSaveSuccess(editorSession, activeSaveRequest)
                viewModelScope.launch {
                    saveJob.join()
                    resetToDefaults()
                }
                return
            }
            viewModelScope.launch {
                val expectedSession = editorSession.value
                val defaultDraft = AppSettingsSerializer.defaultValue.toConfigDraft()
                appSettingsRepository.update {
                    applyConfigDraft(defaultDraft)
                }
                if (editorSession.value == expectedSession) {
                    rotateEditorRecoverySessionAndClearMasqueState {
                        editorSession.compareAndSet(expectedSession, ConnectionEditorSession())
                    }
                }
            }
        }

        private fun restoreEditorDraft() =
            restoreConfigEditorDraftSession(
                scope = viewModelScope,
                recoveryPending = editorRecoveryPending,
                recoveryReady = editorRecoveryReady,
                recoverySessionId = editorRecoverySessionId,
                storeLock = editorRecoveryStoreLock,
                store = editorDraftStore,
                invalidatedSessionIds = invalidatedEditorRecoverySessionIds,
                nextEditorSessionId = editorSessionIds::incrementAndGet,
                onRestored = { session ->
                    editorSession.value = session
                    masqueImports.rebindPendingSession(session.sessionId, editorRecoverySessionId.value)
                    editorRecoveryRestoreFailed = false
                    pendingEditorStartPresetId = null
                },
                onMissing = {
                    val next = newConfigEditorRecoverySessionId()
                    updateEditorRecoverySessionId(next)
                    editorRecoverySessionId.value = next
                    editorRecoveryRestoreFailed = false
                    val pendingPresetId = pendingEditorStartPresetId
                    pendingEditorStartPresetId = null
                    pendingPresetId?.let(::startEditingPreset)
                },
                onFailure = { cause, sessionId ->
                    editorRecoveryRestoreFailed = true
                    editorSession.value =
                        ConnectionEditorSession(
                            sessionId = sessionId,
                            presetId = pendingEditorStartPresetId ?: CustomPresetId,
                            hydrationPending = true,
                        )
                    pendingEditorStartPresetId = null
                    log.e(cause) { "Failed to restore mode editor recovery" }
                    _effects.emit(ConnectionEffect.EditorHydrationFailed(sessionId))
                },
            )
    }
