package com.poyka.ripdpi.ui.screens.connection.mode

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.components.feedback.showRipDpiSnackbar
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.relay.relayChainHopProfileIds
import com.poyka.ripdpi.ui.feature.connection.relay.relayChainHopRemoved
import com.poyka.ripdpi.ui.feature.connection.relay.withRelayChainHopProfileIds
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
internal fun ModeEditorActions.withRemovalUndo(
    drafts: Flow<ConnectionDraft>,
    updateDraft: (ConnectionDraft.() -> ConnectionDraft) -> Unit,
    snackbarHostState: SnackbarHostState,
): ModeEditorActions {
    val scope = rememberCoroutineScope()
    val undoLabel = stringResource(R.string.config_removal_undo)
    val stepRemoved = stringResource(R.string.config_chain_step_removed)
    val hopRemoved = stringResource(R.string.config_relay_chain_hop_removed)
    val undo = RemovalUndo(scope, drafts, updateDraft, snackbarHostState, undoLabel)
    return copy(
        onChainStepRemoved = { chainDsl ->
            undo.remove(
                message = stepRemoved,
                read = { this.chainDsl },
                write = { withChainDsl(it) },
                removal = { withChainDsl(chainDsl) },
            )
        },
        onRelayChainHopRemoved = { index ->
            undo.remove(
                message = hopRemoved,
                read = { relayChainHopProfileIds() },
                write = { withRelayChainHopProfileIds(it) },
                removal = { relayChainHopRemoved(index) },
            )
        },
    )
}

private class RemovalUndo(
    private val scope: CoroutineScope,
    private val drafts: Flow<ConnectionDraft>,
    private val updateDraft: (ConnectionDraft.() -> ConnectionDraft) -> Unit,
    private val snackbarHostState: SnackbarHostState,
    private val undoLabel: String,
) {
    fun <T : Any> remove(
        message: String,
        read: ConnectionDraft.() -> T,
        write: ConnectionDraft.(T) -> ConnectionDraft,
        removal: ConnectionDraft.() -> ConnectionDraft,
    ) {
        var before: T? = null
        var after: T? = null
        updateDraft {
            before = read()
            removal().also { after = it.read() }
        }
        val previous = before
        if (previous == null || previous == after) return
        scope.launch {
            val offer =
                launch {
                    val result =
                        snackbarHostState.showRipDpiSnackbar(
                            message = message,
                            actionLabel = undoLabel,
                            actionTestTag = RipDpiTestTags.ModeEditorUndoRemoval,
                            duration = SnackbarDuration.Long,
                        )
                    if (result == SnackbarResult.ActionPerformed) {
                        updateDraft { if (read() == after) write(previous) else this }
                    }
                }
            val stale =
                launch {
                    drafts.map { it.read() }.dropWhile { it != after }.first { it != after }
                    offer.cancel()
                }
            offer.join()
            stale.cancel()
        }
    }
}
