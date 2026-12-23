package com.poyka.ripdpi.ui.screens.connection.subscription

import android.content.Intent
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.subscription.ImportRejection
import com.poyka.ripdpi.platform.locale.TimestampDate
import com.poyka.ripdpi.platform.locale.localizedTimestamp
import com.poyka.ripdpi.subscription.SubscriptionDetailUiState
import com.poyka.ripdpi.subscription.SubscriptionExpiryItemUiState
import com.poyka.ripdpi.subscription.SubscriptionExpiryStatus
import com.poyka.ripdpi.subscription.SubscriptionOptions
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.chrome.RipDpiEmptyState
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialog
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialogAction
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialogVisuals
import com.poyka.ripdpi.ui.components.scaffold.RipDpiContentScreenScaffold
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.screens.connection.imports.importRejectionText
import com.poyka.ripdpi.ui.security.SecureWindowEffect
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SubscriptionStatusRoute(
    onBack: () -> Unit,
    onAddSubscription: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SubscriptionStatusViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val migrationModel: MigrationStatusViewModel = hiltViewModel()
    val migrations by migrationModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Revealed subscription tokens hide again when the app goes to the background or the screen closes.
    LifecycleStartEffect(viewModel) { onStopOrDispose { viewModel.hideSecrets() } }
    LaunchedEffect(migrationModel) {
        migrationModel.receipts.collect { receipt ->
            try {
                val intent = withContext(Dispatchers.IO) { migrationReceiptShareIntent(context, receipt) }
                context.startActivity(Intent.createChooser(intent, null))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(context, R.string.migration_export_failed, Toast.LENGTH_LONG).show()
            }
        }
    }
    SubscriptionStatusScreen(
        uiState = uiState,
        onBack = onBack,
        onToggleSecrets = viewModel::toggleSecrets,
        onRefresh = viewModel::refresh,
        onDelete = viewModel::delete,
        onAddSubscription = onAddSubscription,
        onSaveOptions = viewModel::saveOptions,
        onUseDeclaredCheck = viewModel::useDeclaredCheck,
        onOpenSource = viewModel::openSource,
        onEditSource = viewModel::editSource,
        onSaveSource = viewModel::saveSource,
        migrationContent = { groupId ->
            migrations[groupId]?.let { state ->
                MigrationStatusCard(
                    state,
                    { tag, url -> migrationModel.check(groupId, tag, url) },
                    { migrationModel.export(groupId) },
                )
            }
        },
        modifier = modifier,
    )
}

@Composable
internal fun SubscriptionStatusScreen(
    uiState: SubscriptionStatusUiState,
    onBack: () -> Unit,
    onToggleSecrets: () -> Unit,
    onRefresh: (String) -> Unit,
    onDelete: (String) -> Unit,
    onAddSubscription: () -> Unit,
    migrationContent: @Composable (String) -> Unit,
    modifier: Modifier = Modifier,
    onSaveOptions: (String, SubscriptionOptions) -> Unit = { _, _ -> },
    onUseDeclaredCheck: (String) -> Unit = {},
    onOpenSource: (String) -> Unit = {},
    onEditSource: (SubscriptionSourceEdit?) -> Unit = {},
    onSaveSource: () -> Unit = {},
) {
    if (uiState.secretsRevealed) SecureWindowEffect()
    uiState.sourceEdit?.let { SubscriptionSourceDialog(it, onEditSource, onSaveSource) }
    var pendingDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
    uiState.summary.items.firstOrNull { it.groupId == pendingDeleteId }?.let { item ->
        SubscriptionDeleteDialog(
            groupName = item.groupName.takeUnless { item.groupId in uiState.addressNamedGroupIds },
            onConfirm = {
                pendingDeleteId = null
                onDelete(item.groupId)
            },
            onCancel = { pendingDeleteId = null },
        )
    }
    RipDpiContentScreenScaffold(
        title = stringResource(R.string.subscription_status_title),
        navigationIcon = RipDpiIcons.Back,
        onNavigationClick = onBack,
        modifier = modifier.ripDpiTestTag(RipDpiTestTags.screen(Route.SubscriptionStatus)),
    ) {
        if (uiState.summary.items.isEmpty()) {
            RipDpiEmptyState(
                icon = RipDpiIcons.Vpn,
                fillViewport = true,
                title = stringResource(R.string.subscription_status_empty_title),
                body = stringResource(R.string.subscription_status_empty_body),
                actionLabel = stringResource(R.string.import_subscription_confirm_title),
                onAction = onAddSubscription,
            )
        } else {
            RipDpiButton(
                text =
                    stringResource(
                        if (uiState.secretsRevealed) {
                            R.string.subscription_status_hide_secrets
                        } else {
                            R.string.subscription_status_reveal_secrets
                        },
                    ),
                onClick = onToggleSecrets,
                modifier = Modifier.fillMaxWidth(),
            )
            uiState.summary.items.forEach { item ->
                SubscriptionStatusCard(
                    item = item,
                    refreshing = uiState.refreshingGroupId == item.groupId,
                    refreshEnabled = uiState.refreshingGroupId == null,
                    refreshFailed = uiState.refreshFailedGroupId == item.groupId,
                    refreshRejection = uiState.refreshRejection,
                    onRefresh = { onRefresh(item.groupId) },
                    deleteStatus = uiState.deleteStatus(item.groupId),
                    onDelete = { pendingDeleteId = item.groupId },
                    migrationContent = { migrationContent(item.groupId) },
                    optionsContent = {
                        uiState.options[item.groupId]?.let { options ->
                            SubscriptionOptionsSection(
                                options = options,
                                saveFailed = uiState.optionsFailedGroupId == item.groupId,
                                onSave = { onSaveOptions(item.groupId, it) },
                                onUseDeclaredCheck = { onUseDeclaredCheck(item.groupId) },
                                editEnabled = uiState.refreshingGroupId == null,
                                onEdit =
                                    { onOpenSource(item.groupId) }
                                        .takeIf { !item.details.isBootstrap || item.details.consumedAtMillis != null },
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun SubscriptionStatusCard(
    item: SubscriptionExpiryItemUiState,
    refreshing: Boolean,
    refreshEnabled: Boolean,
    refreshFailed: Boolean,
    refreshRejection: ImportRejection?,
    onRefresh: () -> Unit,
    deleteStatus: SubscriptionDeleteStatus,
    onDelete: () -> Unit,
    migrationContent: @Composable () -> Unit,
    optionsContent: @Composable () -> Unit,
) {
    RipDpiCard {
        Text(item.groupName, style = RipDpiThemeTokens.type.cardTitle)
        Text(statusText(item), style = RipDpiThemeTokens.type.body)
        Text(
            pluralStringResource(R.plurals.subscription_status_profiles_format, item.memberCount, item.memberCount),
            style = RipDpiThemeTokens.type.body,
        )
        TrafficLines(item.details)
        Text(
            stringResource(
                R.string.subscription_status_last_refresh_format,
                formatDate(item.details.lastUpdatedMillis),
            ),
            style = RipDpiThemeTokens.type.caption,
        )
        Text(
            stringResource(
                R.string.subscription_status_token_expiry_format,
                formatDate(item.details.tokenExpiryMillis),
            ),
            style = RipDpiThemeTokens.type.caption,
        )
        Text(
            stringResource(
                R.string.subscription_status_credential_expiry_format,
                formatDate(item.details.credentialExpiryMillis),
            ),
            style = RipDpiThemeTokens.type.caption,
        )
        Text(
            stringResource(
                R.string.subscription_status_refresh_format,
                refreshStatusText(item),
            ),
            style = RipDpiThemeTokens.type.caption,
        )
        Text(
            stringResource(R.string.subscription_status_url_format, item.details.displayLink),
            style = RipDpiThemeTokens.type.caption,
        )
        Text(
            stringResource(R.string.subscription_status_token_format, item.details.displayToken),
            style = RipDpiThemeTokens.type.caption,
        )
        if (
            item.status == SubscriptionExpiryStatus.EXPIRED ||
            item.status == SubscriptionExpiryStatus.INVALIDATED
        ) {
            Text(
                stringResource(R.string.subscription_status_replacement_help),
                color = RipDpiThemeTokens.colors.destructive,
                style = RipDpiThemeTokens.type.body,
            )
        }
        // A refused payload is named even when the stored failure already says "Refresh failed".
        if (refreshFailed && (item.lastRefreshFailure == null || refreshRejection != null)) {
            Text(
                text =
                    refreshRejection?.let { importRejectionText(it) }
                        ?: stringResource(R.string.subscription_status_refresh_failed),
                style = RipDpiThemeTokens.type.body,
                color = RipDpiThemeTokens.colors.destructive,
            )
        }
        migrationContent()
        if (item.details.refreshable) {
            RipDpiButton(
                text = stringResource(R.string.subscription_status_refresh_action),
                onClick = onRefresh,
                loading = refreshing,
                enabled = refreshEnabled,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        optionsContent()
        SubscriptionDeleteAction(item.groupId, deleteStatus, onDelete)
    }
}

@Composable
private fun TrafficLines(details: SubscriptionDetailUiState) {
    val context = LocalContext.current
    details.usedBytes?.let {
        Text(
            stringResource(
                R.string.subscription_status_traffic_used_format,
                Formatter.formatShortFileSize(context, it),
            ),
            style = RipDpiThemeTokens.type.body,
        )
    }
    details.remainingBytes?.let {
        Text(
            stringResource(
                R.string.subscription_status_traffic_left_format,
                Formatter.formatShortFileSize(context, it),
            ),
            style = RipDpiThemeTokens.type.body,
        )
    }
}

/** One status per card: a running session's use wins over an in-flight delete, which wins over a failed one. */
private enum class SubscriptionDeleteStatus { Ready, InUse, Deleting, Failed }

private fun SubscriptionStatusUiState.deleteStatus(groupId: String): SubscriptionDeleteStatus =
    when (groupId) {
        in inUseGroupIds -> SubscriptionDeleteStatus.InUse
        in deletingGroupIds -> SubscriptionDeleteStatus.Deleting
        deleteFailedGroupId -> SubscriptionDeleteStatus.Failed
        else -> SubscriptionDeleteStatus.Ready
    }

@Composable
private fun SubscriptionDeleteAction(
    groupId: String,
    status: SubscriptionDeleteStatus,
    onDelete: () -> Unit,
) {
    if (status == SubscriptionDeleteStatus.InUse) {
        Text(stringResource(R.string.relay_delete_in_use), style = RipDpiThemeTokens.type.body)
    }
    if (status == SubscriptionDeleteStatus.Failed) {
        val failure = stringResource(R.string.subscription_status_delete_failed)
        Text(
            failure,
            style = RipDpiThemeTokens.type.body,
            color = RipDpiThemeTokens.colors.destructive,
            modifier =
                Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                    error(failure)
                },
        )
    }
    RipDpiButton(
        text = stringResource(R.string.subscription_status_delete_action),
        onClick = onDelete,
        variant = RipDpiButtonVariant.Destructive,
        loading = status == SubscriptionDeleteStatus.Deleting,
        enabled = status == SubscriptionDeleteStatus.Ready || status == SubscriptionDeleteStatus.Failed,
        modifier = Modifier.fillMaxWidth().ripDpiTestTag(RipDpiTestTags.subscriptionDelete(groupId)),
    )
}

@Composable
private fun SubscriptionDeleteDialog(
    groupName: String?,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    RipDpiDialog(
        onDismissRequest = onCancel,
        title =
            groupName?.let { stringResource(R.string.subscription_status_delete_title, it) }
                ?: stringResource(R.string.subscription_status_delete_title_unnamed),
        dismissAction = RipDpiDialogAction(stringResource(R.string.config_cancel), onCancel),
        confirmAction =
            RipDpiDialogAction(
                stringResource(R.string.subscription_status_delete_action),
                onConfirm,
                testTag = RipDpiTestTags.SubscriptionDeleteConfirm,
                destructive = true,
            ),
        visuals = RipDpiDialogVisuals(message = stringResource(R.string.subscription_status_delete_body)),
    )
}

@Composable
private fun refreshStatusText(item: SubscriptionExpiryItemUiState): String =
    when {
        item.lastRefreshFailure == null -> stringResource(R.string.subscription_status_refresh_ready)
        item.lastRefreshFailure.isTerminal -> statusText(item)
        else -> stringResource(R.string.subscription_status_refresh_failed)
    }

@Composable
private fun statusText(item: SubscriptionExpiryItemUiState): String =
    when (item.status) {
        SubscriptionExpiryStatus.ACTIVE -> {
            stringResource(R.string.subscription_status_active)
        }

        SubscriptionExpiryStatus.EXPIRING -> {
            (item.daysRemaining ?: 0L).toInt().let { days ->
                pluralStringResource(R.plurals.subscription_status_expiring_days, days, days)
            }
        }

        SubscriptionExpiryStatus.EXPIRED -> {
            stringResource(R.string.subscription_status_expired)
        }

        SubscriptionExpiryStatus.INVALIDATED -> {
            stringResource(R.string.subscription_status_invalidated)
        }

        SubscriptionExpiryStatus.UNKNOWN -> {
            stringResource(R.string.subscription_status_unknown)
        }
    }

@Composable
private fun formatDate(epochMillis: Long?): String =
    epochMillis?.takeIf { it > 0L }?.let { localizedTimestamp(it, TimestampDate) } ?: "—"
