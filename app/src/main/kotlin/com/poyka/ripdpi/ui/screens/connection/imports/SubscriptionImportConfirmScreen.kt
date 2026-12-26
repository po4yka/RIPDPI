package com.poyka.ripdpi.ui.screens.connection.imports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.poyka.ripdpi.R
import com.poyka.ripdpi.subscription.refresh.subscriptionHost
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.chrome.RipDpiPanelHeader
import com.poyka.ripdpi.ui.components.feedback.RipDpiActionLayout
import com.poyka.ripdpi.ui.components.feedback.WarningBanner
import com.poyka.ripdpi.ui.components.feedback.resolvedActionLayout
import com.poyka.ripdpi.ui.components.foundation.LifecycleEventEffect
import com.poyka.ripdpi.ui.components.scaffold.RipDpiSettingsScaffold
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.security.SecureWindowEffect
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.WarningBannerTone

private const val StackedServerActionsFontScale = 1.3f

/**
 * Subscription-add import-confirmation destination.
 *
 * Minimal by design — the import-confirmation surface, not a full subscription editor.
 * It shows the deep link's pre-filled URL and name (plus a bootstrap badge when the
 * URL path was `/bootstrap/...`) and an "Add" action that persists the subscription
 * through [SubscriptionImportConfirmViewModel]. The user confirms here before any
 * network request is made. Reached from
 * [com.poyka.ripdpi.proxyimport.ImportHandlerActivity] after a
 * `singbox://import-remote-profile?url=…` deep link is parsed.
 */
@Composable
fun SubscriptionImportConfirmRoute(
    importToken: String,
    onBack: () -> Unit,
    onImported: (awgKeyProfileId: String) -> Unit,
    onSelected: (connect: Boolean, awgKeyProfileId: String) -> Unit,
    onUnavailable: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SubscriptionImportConfirmViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val latestOnUnavailable by rememberUpdatedState(onUnavailable)
    LaunchedEffect(viewModel, importToken) {
        if (!viewModel.claimRequest(importToken)) {
            context.toastImportUnavailable()
            latestOnUnavailable()
        }
    }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val addedName = subscriptionDisplayName(uiState)
    LifecycleEventEffect(viewModel.importedEvents) {
        context.toastImported(addedName)
        onImported(it)
    }
    LifecycleEventEffect(viewModel.selectedEvents) { connect ->
        onSelected(connect, viewModel.uiState.value.awgKeyProfileId)
    }

    SubscriptionImportConfirmScreen(
        uiState = uiState,
        // Once the import is saved, Back closes it the same way as Done.
        onBack = { if (uiState.saved) onImported(uiState.awgKeyProfileId) else onBack() },
        onConfirm = viewModel::confirm,
        onCheck = viewModel::check,
        onDone = { onImported(uiState.awgKeyProfileId) },
        onSelectServer = viewModel::select,
        modifier = modifier,
    )
}

@Composable
internal fun SubscriptionImportConfirmScreen(
    uiState: SubscriptionImportConfirmUiState,
    onBack: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    onCheck: () -> Unit = {},
    onDone: () -> Unit = {},
    onSelectServer: (id: String, connect: Boolean) -> Unit = { _, _ -> },
) {
    SecureWindowEffect()
    RipDpiSettingsScaffold(
        itemGap = RipDpiThemeTokens.layout.groupGap,
        title = stringResource(R.string.import_subscription_confirm_title),
        navigationIcon = RipDpiIcons.Back,
        onNavigationClick = onBack,
        navigationContentDescription = stringResource(R.string.navigation_back),
        modifier = modifier.ripDpiTestTag(RipDpiTestTags.screen(Route.SubscriptionImportConfirm())),
    ) {
        val empty = uiState.url.isBlank() && !uiState.localBundle
        item {
            Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md)) {
                SubscriptionImportBanners(uiState)
                SubscriptionImportSummary(uiState, empty)
            }
        }
        if (empty) return@RipDpiSettingsScaffold
        items(uiState.servers, key = { it.id }) { server ->
            ImportedServerCard(server, uiState.selectingServerId, uiState.failedServerId == server.id, onSelectServer)
        }
        item { SubscriptionImportAction(uiState, onConfirm, onCheck, onDone) }
    }
}

@Composable
private fun SubscriptionImportSummary(
    uiState: SubscriptionImportConfirmUiState,
    empty: Boolean,
) {
    if (empty) {
        RipDpiCard {
            RipDpiPanelHeader(
                title = stringResource(R.string.import_profile_confirm_empty_title),
                supporting = stringResource(R.string.import_subscription_confirm_empty_body),
            )
        }
        return
    }
    RipDpiCard {
        RipDpiPanelHeader(
            title =
                if (uiState.servers.isEmpty()) {
                    subscriptionDisplayName(uiState)
                } else {
                    stringResource(R.string.import_done_added, subscriptionDisplayName(uiState))
                },
            supporting =
                listOfNotNull(
                    uiState.serverCount?.let {
                        pluralStringResource(R.plurals.import_subscription_servers, it, it)
                    },
                    uiState.url.takeIf { it.isNotBlank() },
                ).joinToString("\n").ifEmpty { null },
        )
    }
}

@Composable
private fun SubscriptionImportAction(
    uiState: SubscriptionImportConfirmUiState,
    onConfirm: () -> Unit,
    onCheck: () -> Unit,
    onDone: () -> Unit,
) {
    val saved = uiState.saved
    RipDpiButton(
        text =
            stringResource(
                when {
                    saved -> R.string.xray_import_done_action
                    uiState.needsCheck -> R.string.import_subscription_check_action
                    else -> R.string.import_confirm_add_action
                },
            ),
        onClick =
            when {
                saved -> onDone
                uiState.needsCheck -> onCheck
                else -> onConfirm
            },
        enabled = !uiState.importing,
        loading = uiState.importing,
        modifier =
            Modifier.fillMaxWidth().then(
                if (uiState.needsCheck) {
                    Modifier.ripDpiTestTag(
                        RipDpiTestTags.SubscriptionImportCheck,
                    )
                } else {
                    Modifier
                },
            ),
    )
}

@Composable
private fun ImportedServerCard(
    server: ImportedServer,
    selectingServerId: String?,
    selectionFailed: Boolean,
    onSelectServer: (id: String, connect: Boolean) -> Unit,
) {
    RipDpiCard {
        RipDpiPanelHeader(title = server.name)
        if (selectionFailed) {
            Text(
                text = stringResource(R.string.relay_editor_activation_failed),
                style = RipDpiThemeTokens.type.secondaryBody,
                color = RipDpiThemeTokens.colors.destructive,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        val actions: @Composable (Modifier) -> Unit = { button ->
            RipDpiButton(
                text = stringResource(R.string.vpn_connect),
                onClick = { onSelectServer(server.id, true) },
                enabled = selectingServerId == null,
                loading = selectingServerId == server.id,
                variant = RipDpiButtonVariant.Secondary,
                modifier = button.ripDpiTestTag(RipDpiTestTags.importServerConnect(server.id)),
            )
            RipDpiButton(
                text = stringResource(R.string.profile_variants_cta_select),
                onClick = { onSelectServer(server.id, false) },
                enabled = selectingServerId == null,
                variant = RipDpiButtonVariant.Outline,
                modifier = button.ripDpiTestTag(RipDpiTestTags.importServerSelect(server.id)),
            )
        }
        val gap = RipDpiThemeTokens.spacing.sm
        if (RipDpiActionLayout.Adaptive.resolvedActionLayout() == RipDpiActionLayout.Stacked ||
            LocalDensity.current.fontScale >= StackedServerActionsFontScale
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(gap)) { actions(Modifier.fillMaxWidth()) }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) { actions(Modifier.weight(1f)) }
        }
    }
}

private fun subscriptionDisplayName(uiState: SubscriptionImportConfirmUiState): String =
    uiState.name.ifBlank { uiState.fetchedTitle }.ifBlank { subscriptionHost(uiState.url).ifEmpty { uiState.url } }

@Composable
private fun SubscriptionImportBanners(uiState: SubscriptionImportConfirmUiState) {
    if (uiState.bootstrap) {
        WarningBanner(
            title = stringResource(R.string.import_subscription_bootstrap_title),
            message = stringResource(R.string.import_subscription_bootstrap_body),
            tone = WarningBannerTone.Info,
        )
    }
    if (uiState.importFailed) {
        WarningBanner(
            title = stringResource(R.string.strategy_config_import_failed_title),
            message = subscriptionFailureText(uiState.rejection, uiState.refreshFailure, uiState.httpStatus),
            tone = WarningBannerTone.Error,
        )
    }
    if (uiState.skipped.isNotEmpty()) {
        WarningBanner(
            title =
                pluralStringResource(
                    R.plurals.import_entries_skipped,
                    uiState.skipped.size,
                    uiState.skipped.size,
                ),
            message = skippedEntriesText(uiState.skipped),
            tone = WarningBannerTone.Warning,
        )
    }
}
