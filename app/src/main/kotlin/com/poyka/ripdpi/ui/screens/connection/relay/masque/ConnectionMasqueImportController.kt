package com.poyka.ripdpi.ui.screens.connection.relay.masque

import android.net.Uri
import co.touchlab.kermit.Logger
import com.poyka.ripdpi.R
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.security.ImportedMasqueClientIdentity
import com.poyka.ripdpi.security.MasqueClientCredentialImporter
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionEditorSession
import com.poyka.ripdpi.ui.feature.connection.ConnectionEffect
import com.poyka.ripdpi.ui.feature.connection.relay.applyRelayDraftEdit
import com.poyka.ripdpi.ui.feature.connection.runtime.messageResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal class ConnectionMasqueCredentialImportRunner(
    private val scope: CoroutineScope,
    private val importer: MasqueClientCredentialImporter,
    private val beginOperation: (Long, Boolean, Boolean) -> MasqueImportOperation?,
    private val applyDraft: (MasqueImportOperation, ConnectionDraft.() -> ConnectionDraft) -> Boolean,
    private val reportFailure: (MasqueImportOperation, Throwable, Int) -> Unit,
    private val finishOperation: (MasqueImportOperation) -> Unit,
) {
    fun importCertificateChain(
        uri: Uri,
        sessionId: Long,
    ) = importCredential(
        sessionId = sessionId,
        certificate = true,
        errorResource = R.string.config_import_certificate_failed,
        load = { importer.importCertificateChainPem(uri) },
        transform = { certificateChain -> copy(relayMasqueClientCertificateChainPem = certificateChain) },
    )

    fun importPrivateKey(
        uri: Uri,
        sessionId: Long,
    ) = importCredential(
        sessionId = sessionId,
        privateKey = true,
        errorResource = R.string.config_import_private_key_failed,
        load = { importer.importPrivateKeyPem(uri) },
        transform = { privateKey -> copy(relayMasqueClientPrivateKeyPem = privateKey) },
    )

    fun importPkcs12(
        uri: Uri,
        password: String?,
        sessionId: Long,
    ) = importCredential(
        sessionId = sessionId,
        certificate = true,
        privateKey = true,
        errorResource = R.string.config_import_pkcs12_failed,
        load = { importer.importPkcs12Identity(uri, password) },
        transform = ConnectionDraft::withImportedMasqueIdentity,
    )

    private fun <T> importCredential(
        sessionId: Long,
        certificate: Boolean = false,
        privateKey: Boolean = false,
        errorResource: Int,
        load: suspend () -> T,
        transform: ConnectionDraft.(T) -> ConnectionDraft,
    ): Boolean {
        val operation = beginOperation(sessionId, certificate, privateKey) ?: return false
        scope.launch {
            try {
                val result = runCatching { load() }
                val error = result.exceptionOrNull()
                when {
                    error is CancellationException -> {
                        throw error
                    }

                    error != null -> {
                        reportFailure(operation, error, errorResource)
                    }

                    else -> {
                        applyDraft(operation) { transform(result.getOrThrow()) }
                    }
                }
            } finally {
                finishOperation(operation)
            }
        }
        return true
    }
}

internal class ConnectionMasqueImportSessionCoordinator(
    private val editorSession: MutableStateFlow<ConnectionEditorSession>,
    private val operationLock: Any,
    private val generations: ConnectionMasqueImportGenerationTracker,
    private val log: Logger,
    private val effects: MutableSharedFlow<ConnectionEffect>,
    private val stringResolver: StringResolver,
) {
    private val _inFlightOperations = MutableStateFlow<Set<MasqueImportOperation>>(emptySet())
    val inFlightOperations: StateFlow<Set<MasqueImportOperation>> = _inFlightOperations.asStateFlow()

    fun begin(
        expectedSessionId: Long,
        certificate: Boolean = false,
        privateKey: Boolean = false,
    ): MasqueImportOperation? =
        synchronized(operationLock) {
            if (!isCurrentEditorSession(expectedSessionId)) {
                null
            } else {
                generations
                    .begin(
                        sessionId = expectedSessionId,
                        certificate = certificate,
                        privateKey = privateKey,
                    ).also { operation ->
                        _inFlightOperations.value += operation
                    }
            }
        }

    fun finish(operation: MasqueImportOperation) {
        synchronized(operationLock) {
            _inFlightOperations.value -= operation
        }
    }

    fun hasInFlightImport(sessionId: Long): Boolean =
        synchronized(operationLock) {
            _inFlightOperations.value.any { operation -> operation.sessionId == sessionId }
        }

    fun updateDraft(
        operation: MasqueImportOperation,
        transform: ConnectionDraft.() -> ConnectionDraft,
    ): Boolean =
        synchronized(operationLock) {
            if (isCurrentImport(operation)) {
                updateConfigDraftForSession(editorSession, operation.sessionId, transform)
            } else {
                false
            }
        }

    fun reportFailure(
        operation: MasqueImportOperation,
        error: Throwable,
        messageResource: Int,
    ) {
        synchronized(operationLock) {
            if (isCurrentImport(operation)) {
                log.e(error) { "Failed to import MASQUE client credential" }
                effects.tryEmit(ConnectionEffect.Message(stringResolver.getString(messageResource)))
            }
        }
    }

    private fun isCurrentImport(operation: MasqueImportOperation): Boolean =
        isCurrentEditorSession(operation.sessionId) && generations.isCurrent(operation)

    private fun isCurrentEditorSession(expectedSessionId: Long): Boolean =
        editorSession.value.let { current ->
            current.sessionId == expectedSessionId &&
                current.presetId != null &&
                !current.hydrationPending &&
                !current.savePending
        }
}

private fun updateConfigDraftForSession(
    editorSession: MutableStateFlow<ConnectionEditorSession>,
    expectedSessionId: Long,
    transform: ConnectionDraft.() -> ConnectionDraft,
): Boolean {
    while (true) {
        val current = editorSession.value
        if (current.sessionId != expectedSessionId || current.presetId == null || current.hydrationPending) {
            return false
        }
        val updated =
            current.copy(
                draft = requireNotNull(current.draft).applyRelayDraftEdit(transform),
                draftRevision = current.draftRevision + 1,
            )
        if (editorSession.compareAndSet(current, updated)) return true
    }
}

private fun ConnectionDraft.withImportedMasqueIdentity(identity: ImportedMasqueClientIdentity): ConnectionDraft =
    copy(
        relayMasqueClientCertificateChainPem = identity.certificateChainPem,
        relayMasqueClientPrivateKeyPem = identity.privateKeyPem,
    )
