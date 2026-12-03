package com.poyka.ripdpi.ui.screens.settings.advanced.routing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.poyka.ripdpi.R
import com.poyka.ripdpi.service.session.config.LearnedHostActionResult
import com.poyka.ripdpi.service.session.config.LearnedHostEntry
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.cards.SettingsRow
import com.poyka.ripdpi.ui.components.feedback.RipDpiBottomSheet
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialog
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialogAction
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialogVisuals
import com.poyka.ripdpi.ui.components.feedback.RipDpiSheetScrollPolicy
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldBehavior
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.RipDpiDialogTone

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LearnedHostsRoute(
    onDismiss: () -> Unit,
    viewModel: LearnedHostsViewModel = hiltViewModel(),
    title: String = stringResource(R.string.host_autolearn_entries),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose {}
    }
    RipDpiBottomSheet(
        title = title,
        onDismissRequest = onDismiss,
        scrollPolicy = RipDpiSheetScrollPolicy.Content,
    ) {
        LearnedHostsContent(
            state,
            viewModel::search,
            viewModel::more,
            viewModel::refresh,
            viewModel::recheck,
            viewModel::forget,
        )
    }
}

@Composable
internal fun LearnedHostsContent(
    state: LearnedHostsUiState,
    onSearch: (String) -> Unit,
    onMore: () -> Unit,
    onRefresh: () -> Unit,
    onRecheck: (LearnedHostEntry) -> Unit,
    onForget: (LearnedHostEntry) -> Unit,
) {
    var expanded by remember { mutableStateOf<Pair<String, String>?>(null) }
    var confirming by remember { mutableStateOf<LearnedHostEntry?>(null) }
    val spacing = RipDpiThemeTokens.spacing
    Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
        RipDpiTextField(
            value = state.query,
            onValueChange = onSearch,
            behavior = RipDpiTextFieldBehavior(enabled = !state.changing),
            decoration = RipDpiTextFieldDecoration(label = stringResource(R.string.host_autolearn_search)),
        )
        LearnedHostStatus(state)
        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
            items(state.hosts, key = { "${it.scope.length}:${it.scope}${it.host}" }) { host ->
                val key = host.scope to host.host
                SettingsRow(
                    title = host.host,
                    subtitle = learnedNetworkLabel(host),
                    onClick = { expanded = if (expanded == key) null else key },
                    showChevron = true,
                )
                if (expanded == key) {
                    LearnedHostDetail(host, !state.changing && !state.loading, onRecheck) { confirming = it }
                }
            }
            if (!state.loading && (state.failed || state.next != null)) {
                item {
                    val label =
                        if (state.failed) {
                            R.string.strategy_config_restore_retry
                        } else {
                            R.string.host_autolearn_more
                        }
                    RipDpiButton(
                        text = stringResource(label),
                        enabled = !state.changing,
                        onClick = if (state.next == null) onRefresh else onMore,
                        variant = RipDpiButtonVariant.Outline,
                    )
                }
            }
        }
    }
    confirming?.let { host ->
        ForgetLearnedHostDialog(host, onDismiss = { confirming = null }) {
            confirming = null
            onForget(host)
        }
    }
}

@Composable
private fun ForgetLearnedHostDialog(
    host: LearnedHostEntry,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    RipDpiDialog(
        title = stringResource(R.string.host_autolearn_forget_one, host.host),
        visuals = RipDpiDialogVisuals(message = learnedNetworkLabel(host), tone = RipDpiDialogTone.Destructive),
        onDismissRequest = onDismiss,
        dismissAction = RipDpiDialogAction(stringResource(android.R.string.cancel), onClick = onDismiss),
        confirmAction =
            RipDpiDialogAction(
                stringResource(R.string.confirm_forget_learned_hosts_confirm),
                destructive = true,
                onClick = onConfirm,
            ),
    )
}

@Composable
internal fun learnedNetworkLabel(host: LearnedHostEntry): String =
    stringResource(
        if (host.canRecheck) R.string.host_autolearn_current_scope else R.string.diagnostics_network_fallback_title,
        host.scope,
    )

@Composable
private fun LearnedHostStatus(state: LearnedHostsUiState) {
    state.notice?.let { (host, result) ->
        val label =
            when (result) {
                LearnedHostActionResult.Forgotten -> R.string.host_autolearn_forgotten
                LearnedHostActionResult.Answered -> R.string.host_autolearn_answered
                LearnedHostActionResult.NoReply -> R.string.host_autolearn_no_reply
                LearnedHostActionResult.Unavailable -> R.string.host_autolearn_recheck_unavailable
                LearnedHostActionResult.Stale -> R.string.host_autolearn_stale
                LearnedHostActionResult.Busy -> R.string.host_autolearn_busy
                LearnedHostActionResult.Failed -> R.string.host_autolearn_failed
            }
        Text(stringResource(label, host), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    val status =
        when {
            state.changing || state.loading -> R.string.cd_loading
            state.failed -> R.string.host_autolearn_load_failed
            state.hosts.isEmpty() && state.query.isBlank() -> R.string.host_autolearn_empty
            state.hosts.isEmpty() -> R.string.history_no_results_title
            else -> null
        }
    status?.let { Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
}
