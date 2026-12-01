package com.poyka.ripdpi.backup

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.backup.BackupArchiveTooLargeException
import com.poyka.ripdpi.data.backup.BackupDecryptionException
import com.poyka.ripdpi.data.backup.BackupEncryption
import com.poyka.ripdpi.data.backup.BackupMaxArchiveBytes
import com.poyka.ripdpi.data.store.backup.BackupPreviewResult
import com.poyka.ripdpi.data.store.backup.BackupRestoreUseCase
import com.poyka.ripdpi.data.store.backup.RestoreResult
import com.poyka.ripdpi.data.store.backup.RestoreSelection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/**
 * Owns the import-preview, selection editing, and confirmed-restore workflows.
 *
 * Reads the picked stream on [ioDispatcher], parses/restores on [defaultDispatcher]
 * (both default to the exact dispatchers the ViewModel used historically, so
 * production behavior is unchanged; tests inject test dispatchers). The coordinator
 * mutates the single ViewModel-owned [BackupRestoreUiState] via [updateState] and
 * reads it via [currentState], flipping the in-flight flag BEFORE emitting any
 * terminal effect.
 */
internal class BackupImportCoordinator(
    private val scope: CoroutineScope,
    private val restoreUseCase: BackupRestoreUseCase,
    private val currentState: () -> BackupRestoreUiState,
    private val updateState: ((BackupRestoreUiState) -> BackupRestoreUiState) -> Unit,
    private val emitRestoreEffect: (BackupRestoreEffect) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val maxImportBytes: Int = BackupMaxArchiveBytes,
) {
    private var pendingEncryptedArchive: ByteArray? = null
    private var unlockJob: Job? = null

    init {
        require(maxImportBytes > 0) { "maxImportBytes must be positive" }
    }

    /**
     * Reads the picked backup file via [openInput] and computes a preview WITHOUT
     * touching any live store. On success the preview sheet is shown; a newer schema
     * or malformed JSON surfaces a one-shot effect and no preview.
     *
     * [openInput] returns the SAF source stream (or `null` if cancelled). The stream
     * is fully read and closed here.
     */
    fun openImport(openInput: () -> InputStream?) {
        if (currentState().importing || currentState().restoring) return
        updateState { it.copy(importing = true) }
        scope.launch {
            var phase = "read"
            val outcome =
                try {
                    val bytes =
                        withContext(ioDispatcher) {
                            openInput()?.use { readBoundedBytes(it, maxImportBytes) }
                        }
                    if (bytes == null) {
                        OpenImportOutcome.Cancelled
                    } else if (BackupEncryption.isEncrypted(bytes)) {
                        OpenImportOutcome.Encrypted(bytes)
                    } else {
                        phase = "parse"
                        previewOutcome(decodeUtf8(bytes))
                    }
                } catch (cancelled: CancellationException) {
                    updateState { it.copy(importing = false) }
                    throw cancelled
                } catch (_: BackupArchiveTooLargeException) {
                    OpenImportOutcome.TooLarge
                } catch (
                    @Suppress("TooGenericExceptionCaught") failure: Exception,
                ) {
                    Logger.w(tag = LogTags.DATA) {
                        "Backup import failed: phase=$phase error=${failure.javaClass.simpleName}"
                    }
                    OpenImportOutcome.Malformed
                }
            when (outcome) {
                OpenImportOutcome.Cancelled -> {
                    updateState { it.copy(importing = false) }
                }

                is OpenImportOutcome.Encrypted -> {
                    pendingEncryptedArchive = outcome.archive
                    updateState { it.copy(importing = false, encryptedImportPending = true) }
                }

                else -> {
                    applyOutcome(outcome)
                }
            }
        }
    }

    /** Authenticates the pending FULL archive and opens the normal restore preview. */
    fun unlockEncryptedImport(passphrase: CharArray) {
        if (pendingEncryptedArchive == null || currentState().importing || currentState().restoring) return
        // A private copy: cancelEncryptedImport zeroes the pending archive while decryption may still read it.
        val archive = checkNotNull(pendingEncryptedArchive).copyOf()
        updateState { it.copy(importing = true) }
        unlockJob =
            scope.launch { unlock(archive, passphrase) }.also { job ->
                // Also runs when the dialog is cancelled before the unlock coroutine started.
                job.invokeOnCompletion {
                    passphrase.fill('\u0000')
                    archive.fill(0)
                }
            }
    }

    private suspend fun unlock(
        archive: ByteArray,
        passphrase: CharArray,
    ) {
        val outcome =
            try {
                val json = withContext(defaultDispatcher) { BackupEncryption.decryptToString(archive, passphrase) }
                previewOutcome(json)
            } catch (cancelled: CancellationException) {
                // The decrypt is not interruptible, so this runs late; a dismissed dialog already cleared
                // importing, and a newer import may own the flag by now.
                if (isCurrentUnlock()) updateState { it.copy(importing = false) }
                throw cancelled
            } catch (_: BackupDecryptionException) {
                // A wrong passphrase found only after the dialog was dismissed: same late unwind, stay silent.
                if (isCurrentUnlock()) {
                    updateState { it.copy(importing = false) }
                    emitRestoreEffect(BackupRestoreEffect.DecryptionFailed)
                }
                return
            } finally {
                passphrase.fill('\u0000')
            }
        pendingEncryptedArchive?.fill(0)
        pendingEncryptedArchive = null
        applyOutcome(outcome, encryptedImportPending = false, encrypted = true)
    }

    private suspend fun isCurrentUnlock(): Boolean = unlockJob === currentCoroutineContext()[Job]

    fun cancelEncryptedImport() {
        unlockJob?.cancel()
        unlockJob = null
        pendingEncryptedArchive?.fill(0)
        pendingEncryptedArchive = null
        updateState { it.copy(encryptedImportPending = false, importing = false) }
    }

    /** Toggles one restore category in the active preview. */
    fun setProfilesAndGroupsSelected(selected: Boolean) = updateSelection { it.copy(profilesAndGroups = selected) }

    fun setRoutesSelected(selected: Boolean) = updateSelection { it.copy(routes = selected) }

    fun setSettingsSelected(selected: Boolean) = updateSelection { it.copy(settings = selected) }

    private fun updateSelection(transform: (RestoreSelection) -> RestoreSelection) {
        updateState { state ->
            val preview = state.importPreview ?: return@updateState state
            state.copy(importPreview = preview.copy(selection = transform(preview.selection)))
        }
    }

    /** Dismisses the import-preview sheet without restoring. */
    fun cancelImport() {
        updateState { it.copy(importPreview = null) }
    }

    private suspend fun previewOutcome(json: String): OpenImportOutcome =
        when (val result = withContext(defaultDispatcher) { restoreUseCase.preview(json) }) {
            is BackupPreviewResult.Ready -> {
                OpenImportOutcome.Ready(json, result)
            }

            is BackupPreviewResult.UnsupportedVersion -> {
                OpenImportOutcome.UnsupportedVersion(result.found, result.supported)
            }

            is BackupPreviewResult.Malformed -> {
                OpenImportOutcome.Malformed
            }
        }

    private fun applyOutcome(
        outcome: OpenImportOutcome,
        encryptedImportPending: Boolean = currentState().encryptedImportPending,
        encrypted: Boolean = false,
    ) {
        when (outcome) {
            OpenImportOutcome.Cancelled,
            is OpenImportOutcome.Encrypted,
            -> {
                error("Unexpected deferred import outcome")
            }

            is OpenImportOutcome.Ready -> {
                val preview = outcome.result.preview
                updateState {
                    it.copy(
                        importing = false,
                        encryptedImportPending = encryptedImportPending,
                        importPreview =
                            BackupImportPreview(
                                json = outcome.json,
                                preview = preview,
                                selection =
                                    RestoreSelection(
                                        profilesAndGroups = preview.canRestoreProfilesAndGroups,
                                        routes = preview.ruleCount > 0,
                                        settings = preview.settingCount > 0,
                                    ),
                                encrypted = encrypted,
                            ),
                    )
                }
            }

            is OpenImportOutcome.UnsupportedVersion -> {
                updateState { it.copy(importing = false, encryptedImportPending = encryptedImportPending) }
                emitRestoreEffect(BackupRestoreEffect.UnsupportedVersion(outcome.found, outcome.supported))
            }

            OpenImportOutcome.TooLarge -> {
                updateState { it.copy(importing = false, encryptedImportPending = encryptedImportPending) }
                emitRestoreEffect(BackupArchiveTooLarge)
            }

            OpenImportOutcome.Malformed -> {
                updateState { it.copy(importing = false, encryptedImportPending = encryptedImportPending) }
                emitRestoreEffect(BackupRestoreEffect.Malformed)
            }
        }
    }

    /**
     * Applies the staged restore for the active preview's selection. On success the
     * [BackupRestoreEffect.Restored] effect is emitted; the screen restarts the
     * process. Malformed JSON or a newer schema aborts without touching live data
     * (the use case re-validates from the same bytes).
     */
    fun confirmRestore() {
        val state = currentState()
        val preview = state.importPreview
        when {
            preview == null || state.restoring -> {
            }

            !preview.selection.any -> {
                emitRestoreEffect(BackupRestoreEffect.NothingSelected)
            }

            else -> {
                updateState { it.copy(restoring = true) }
                scope.launch {
                    val effect =
                        try {
                            withContext(defaultDispatcher) {
                                restoreUseCase.restore(preview.json, preview.selection)
                            }.toEffect()
                        } catch (cancelled: CancellationException) {
                            updateState { it.copy(restoring = false) }
                            throw cancelled
                        } catch (_: Exception) {
                            BackupRestoreEffect.Malformed
                        }
                    updateState { it.copy(restoring = false, importPreview = null) }
                    emitRestoreEffect(effect)
                }
            }
        }
    }
}

private sealed interface OpenImportOutcome {
    data object Cancelled : OpenImportOutcome

    data class Encrypted(
        val archive: ByteArray,
    ) : OpenImportOutcome

    data class Ready(
        val json: String,
        val result: BackupPreviewResult.Ready,
    ) : OpenImportOutcome

    data class UnsupportedVersion(
        val found: Int,
        val supported: Int,
    ) : OpenImportOutcome

    data object TooLarge : OpenImportOutcome

    data object Malformed : OpenImportOutcome
}

private fun RestoreResult.toEffect(): BackupRestoreEffect =
    when (this) {
        is RestoreResult.Success -> BackupRestoreEffect.Restored
        is RestoreResult.UnsupportedVersion -> BackupRestoreEffect.UnsupportedVersion(found, supported)
        is RestoreResult.Aborted -> BackupRestoreEffect.Malformed
        RestoreResult.NothingSelected -> BackupRestoreEffect.NothingSelected
    }

private fun readBoundedBytes(
    input: InputStream,
    maxBytes: Int,
): ByteArray {
    require(maxBytes > 0) { "maxBytes must be positive" }
    val output = ByteArrayOutputStream(minOf(DEFAULT_BUFFER_SIZE, maxBytes))
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0

    while (true) {
        val read = input.read(buffer)
        if (read == -1) break
        if (read > maxBytes - total) throw BackupArchiveTooLargeException()
        output.write(buffer, 0, read)
        total += read
    }

    return output.toByteArray()
}

private fun decodeUtf8(bytes: ByteArray): String =
    Charsets.UTF_8
        .newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
