package com.poyka.ripdpi.ui.components.feedback

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.state.RipDpiDialogTone

@Composable
internal fun unsavedChangesBack(
    dirty: Boolean,
    onBack: () -> Unit,
): () -> Unit {
    var confirming by remember { mutableStateOf(false) }
    val requestBack = { if (dirty) confirming = true else onBack() }
    BackHandler(enabled = dirty, onBack = requestBack)
    if (confirming) {
        UnsavedChangesDialog(
            onKeepEditing = { confirming = false },
            onDiscard = {
                confirming = false
                onBack()
            },
        )
    }
    return requestBack
}

@Composable
fun UnsavedChangesDialog(
    onKeepEditing: () -> Unit,
    onDiscard: () -> Unit,
) {
    RipDpiDialog(
        onDismissRequest = onKeepEditing,
        title = stringResource(R.string.unsaved_changes_title),
        dialogTestTag = RipDpiTestTags.UnsavedChangesDialog,
        dismissAction =
            RipDpiDialogAction(
                label = stringResource(R.string.unsaved_changes_keep_editing),
                onClick = onKeepEditing,
                testTag = RipDpiTestTags.UnsavedChangesKeepEditing,
            ),
        confirmAction =
            RipDpiDialogAction(
                label = stringResource(R.string.unsaved_changes_discard),
                destructive = true,
                onClick = onDiscard,
                testTag = RipDpiTestTags.UnsavedChangesDiscard,
            ),
        visuals =
            RipDpiDialogVisuals(
                message = stringResource(R.string.unsaved_changes_body),
                tone = RipDpiDialogTone.Destructive,
            ),
    )
}
