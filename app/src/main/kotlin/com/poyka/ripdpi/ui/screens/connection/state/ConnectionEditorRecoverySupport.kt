package com.poyka.ripdpi.ui.screens.connection.state

import androidx.lifecycle.SavedStateHandle
import co.touchlab.kermit.Logger
import com.poyka.ripdpi.ui.feature.connection.ConnectionEditorSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val ConnectionEditorRecoveryPersistenceRetryDelayMillis = 1_000L

internal fun readInvalidatedConfigEditorRecoverySessionIds(savedStateHandle: SavedStateHandle): List<String> =
    savedStateHandle
        .get<ArrayList<String>>(ConnectionEditorInvalidatedRecoverySessionIdsSavedStateKey)
        .orEmpty()
        .filter(::isValidConfigEditorRecoverySessionId)

internal fun configEditorRecoverySessionRecorder(savedStateHandle: SavedStateHandle): (String) -> Unit =
    { value ->
        val invalidated =
            (readInvalidatedConfigEditorRecoverySessionIds(savedStateHandle) + value)
                .distinct()
                .takeLast(ConnectionEditorMaxInvalidatedSessionIds)
        savedStateHandle[ConnectionEditorInvalidatedRecoverySessionIdsSavedStateKey] = ArrayList(invalidated)
    }

internal fun observeConfigEditorDraftRecovery(
    scope: CoroutineScope,
    editorSession: MutableStateFlow<ConnectionEditorSession>,
    recoverySessionId: MutableStateFlow<String>,
    recoveryReady: MutableStateFlow<Boolean>,
    persistenceError: MutableStateFlow<Boolean>,
    storeLock: Mutex,
    store: ConnectionEditorDraftStore,
    log: Logger,
) {
    scope.launch {
        combine(
            editorSession,
            recoverySessionId,
            recoveryReady,
        ) { session, sessionId, ready ->
            ConnectionEditorRecoverySnapshot(session, sessionId, ready)
        }.collectLatest { snapshot ->
            if (!snapshot.ready) return@collectLatest
            while (true) {
                val failure =
                    runCatching {
                        storeLock.withLock {
                            if (snapshot.session.isDirty) {
                                store.persist(snapshot.recoverySessionId, snapshot.session)
                            } else {
                                store.delete(snapshot.recoverySessionId)
                            }
                        }
                    }.exceptionOrNull()
                when (failure) {
                    null -> {
                        persistenceError.value = false
                        return@collectLatest
                    }

                    is CancellationException -> {
                        throw failure
                    }

                    else -> {
                        log.e(failure) { "Failed to update mode editor recovery" }
                        if (snapshot.session.isDirty) persistenceError.value = true
                        delay(ConnectionEditorRecoveryPersistenceRetryDelayMillis)
                    }
                }
            }
        }
    }
}

internal suspend fun restoreConfigEditorDraftRecovery(
    storeLock: Mutex,
    store: ConnectionEditorDraftStore,
    invalidatedSessionIds: Collection<String>,
    recoverySessionId: String,
): ConnectionEditorDraftRestoreResult =
    runCatching {
        storeLock.withLock {
            invalidatedSessionIds.forEach { invalidatedSessionId ->
                store.invalidate(invalidatedSessionId)
            }
            store.restore(recoverySessionId)
        }
    }.getOrElse { failure ->
        if (failure is CancellationException) throw failure
        ConnectionEditorDraftRestoreResult.RestoreFailed(failure)
    }

internal fun restoreConfigEditorDraftSession(
    scope: CoroutineScope,
    recoveryPending: MutableStateFlow<Boolean>,
    recoveryReady: MutableStateFlow<Boolean>,
    recoverySessionId: MutableStateFlow<String>,
    storeLock: Mutex,
    store: ConnectionEditorDraftStore,
    invalidatedSessionIds: Collection<String>,
    nextEditorSessionId: () -> Long,
    onRestored: (ConnectionEditorSession) -> Unit,
    onMissing: () -> Unit,
    onFailure: suspend (Throwable, Long) -> Unit,
) {
    if (recoveryPending.value) return
    recoveryPending.value = true
    recoveryReady.value = false
    scope.launch {
        val sessionId = recoverySessionId.value
        val result =
            restoreConfigEditorDraftRecovery(
                storeLock = storeLock,
                store = store,
                invalidatedSessionIds = invalidatedSessionIds,
                recoverySessionId = sessionId,
            )
        if (recoverySessionId.value != sessionId) return@launch
        when (result) {
            is ConnectionEditorDraftRestoreResult.Restored -> {
                recoveryPending.value = false
                recoveryReady.value = true
                onRestored(
                    result.session.copy(
                        sessionId = nextEditorSessionId(),
                        hydrationPending = false,
                        savePending = false,
                        suppressSaveSuccess = false,
                    ),
                )
            }

            ConnectionEditorDraftRestoreResult.MissingOrInvalid -> {
                recoveryPending.value = false
                recoveryReady.value = true
                onMissing()
            }

            is ConnectionEditorDraftRestoreResult.RestoreFailed -> {
                recoveryPending.value = false
                onFailure(result.cause, nextEditorSessionId())
            }
        }
    }
}

internal suspend fun rotateConfigEditorRecoverySession(
    previousSessionId: String,
    recoveryPending: MutableStateFlow<Boolean>,
    recoveryReady: MutableStateFlow<Boolean>,
    persistenceError: MutableStateFlow<Boolean>,
    storeLock: Mutex,
    store: ConnectionEditorDraftStore,
    transitionAfterInvalidation: () -> Boolean,
    onInvalidationFailure: suspend (Throwable) -> Unit,
    onInvalidated: (String) -> Unit,
    onRotationSucceeded: () -> Unit,
    newSessionId: () -> String,
    updateSessionId: (String) -> Unit,
): Boolean {
    recoveryPending.value = true
    recoveryReady.value = false
    val failure =
        runCatching {
            withContext(NonCancellable) {
                storeLock.withLock {
                    store.invalidate(previousSessionId)
                }
            }
        }.exceptionOrNull()
    if (failure != null) {
        if (failure is CancellationException) throw failure
        recoveryPending.value = false
        recoveryReady.value = true
        onInvalidationFailure(failure)
        return false
    }
    val transitioned = transitionAfterInvalidation()
    onInvalidated(previousSessionId)
    onRotationSucceeded()
    val next = newSessionId()
    updateSessionId(next)
    persistenceError.value = false
    recoveryReady.value = true
    recoveryPending.value = false
    return transitioned
}

internal fun configEditorRecoveryRotator(
    previousSessionId: () -> String,
    recoveryPending: MutableStateFlow<Boolean>,
    recoveryReady: MutableStateFlow<Boolean>,
    persistenceError: MutableStateFlow<Boolean>,
    storeLock: Mutex,
    store: ConnectionEditorDraftStore,
    onInvalidationFailure: suspend (Throwable) -> Unit,
    onInvalidated: (String) -> Unit,
    onRotationSucceeded: () -> Unit,
    newSessionId: () -> String,
    updateSessionId: (String) -> Unit,
): suspend (() -> Boolean) -> Boolean =
    { transitionAfterInvalidation ->
        rotateConfigEditorRecoverySession(
            previousSessionId = previousSessionId(),
            recoveryPending = recoveryPending,
            recoveryReady = recoveryReady,
            persistenceError = persistenceError,
            storeLock = storeLock,
            store = store,
            transitionAfterInvalidation = transitionAfterInvalidation,
            onInvalidationFailure = onInvalidationFailure,
            onInvalidated = onInvalidated,
            onRotationSucceeded = onRotationSucceeded,
            newSessionId = newSessionId,
            updateSessionId = updateSessionId,
        )
    }

internal fun clearingConfigEditorRecoveryRotator(
    rotateRecoverySession: suspend (() -> Boolean) -> Boolean,
    clearRetainedUiState: () -> Unit,
): suspend (() -> Boolean) -> Boolean =
    { transitionAfterInvalidation ->
        rotateRecoverySession {
            transitionAfterInvalidation().also { transitioned ->
                if (transitioned) clearRetainedUiState()
            }
        }
    }
