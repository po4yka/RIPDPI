package com.poyka.ripdpi.ui.screens.connection.subscription

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.chrome.RipDpiEmptyState
import com.poyka.ripdpi.ui.components.chrome.RipDpiPanelHeader
import com.poyka.ripdpi.ui.components.feedback.WarningBanner
import com.poyka.ripdpi.ui.components.scaffold.RipDpiContentScreenScaffold
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.RipDpiCardVariant
import com.poyka.ripdpi.ui.theme.state.WarningBannerTone
import kotlinx.collections.immutable.toImmutableList

@Composable
fun SubscriptionFailoverRoute(
    onBack: () -> Unit,
    onAddSubscription: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SubscriptionFailoverViewModel = hiltViewModel(),
) {
    val localeTags = LocalConfiguration.current.locales.toLanguageTags()
    LaunchedEffect(viewModel, localeTags) {
        viewModel.onLocaleChanged(localeTags)
    }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    SubscriptionFailoverScreen(
        uiState = uiState,
        onBack = onBack,
        onAddSubscription = onAddSubscription,
        modifier = modifier,
    )
}

@Composable
fun SubscriptionFailoverScreen(
    uiState: SubscriptionFailoverUiState,
    onBack: () -> Unit,
    onAddSubscription: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RipDpiContentScreenScaffold(
        title = stringResource(R.string.title_subscription_failover),
        navigationIcon = RipDpiIcons.Back,
        onNavigationClick = onBack,
        modifier = modifier.ripDpiTestTag(RipDpiTestTags.screen(Route.SubscriptionFailover)),
    ) {
        uiState.subscriptionAlert?.let { alert ->
            WarningBanner(
                title = alert.title,
                message = alert.message,
                tone =
                    when (alert.tone) {
                        SubscriptionAlertTone.ERROR -> WarningBannerTone.Error
                        SubscriptionAlertTone.WARNING -> WarningBannerTone.Warning
                    },
                testTag = RipDpiTestTags.SubscriptionLifecycleBanner,
            )
        }
        // Without servers the summary only repeats the empty state, so show one of them.
        if (uiState.hasServers) {
            SubscriptionFailoverSummary(uiState)
            uiState.servers.forEach { server ->
                SubscriptionServerRow(server)
            }
            SubscriptionFailoverTimeline(uiState.events)
        } else {
            RipDpiEmptyState(
                icon = RipDpiIcons.Vpn,
                // A lifecycle banner above shares the screen, so the block cannot claim the whole viewport.
                fillViewport = uiState.subscriptionAlert == null,
                title = stringResource(R.string.subscription_failover_empty_title),
                body = stringResource(R.string.subscription_failover_empty_body),
                actionLabel = stringResource(R.string.import_subscription_confirm_title),
                onAction = onAddSubscription,
            )
        }
    }
}

@Composable
private fun SubscriptionFailoverSummary(uiState: SubscriptionFailoverUiState) {
    RipDpiCard(variant = RipDpiCardVariant.Tonal) {
        RipDpiPanelHeader(title = stringResource(R.string.subscription_failover_summary_title))
        Text(
            text = uiState.summary,
            style = RipDpiThemeTokens.type.body,
            color = RipDpiThemeTokens.colors.mutedForeground,
        )
        Text(
            text = uiState.activeServerLabel,
            style = RipDpiThemeTokens.type.caption,
            color = RipDpiThemeTokens.colors.mutedForeground,
        )
    }
}

@Composable
internal fun SubscriptionServerRow(server: SubscriptionServerUiState) {
    RipDpiCard {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.sm),
        ) {
            Column {
                Text(
                    text = server.name,
                    style = RipDpiThemeTokens.type.bodyEmphasis,
                    color = RipDpiThemeTokens.colors.foreground,
                )
                Text(
                    text = "${server.positionLabel} · ${server.endpoint}",
                    style = RipDpiThemeTokens.type.caption,
                    color = RipDpiThemeTokens.colors.mutedForeground,
                )
            }
            Text(
                text = stringResource(server.status.labelRes),
                modifier = Modifier.width(IntrinsicSize.Max),
                style = RipDpiThemeTokens.type.bodyEmphasis,
                color = server.status.color(),
            )
        }
        Text(
            text = server.detail,
            style = RipDpiThemeTokens.type.caption,
            color = RipDpiThemeTokens.colors.mutedForeground,
        )
    }
}

@Composable
private fun SubscriptionFailoverTimeline(events: List<SubscriptionFailoverEventUiState>) {
    RipDpiCard {
        RipDpiPanelHeader(title = stringResource(R.string.subscription_failover_timeline_title))
        if (events.isEmpty()) {
            Text(
                text = stringResource(R.string.subscription_failover_timeline_empty),
                style = RipDpiThemeTokens.type.body,
                color = RipDpiThemeTokens.colors.mutedForeground,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.sm)) {
                events.forEach { event ->
                    Text(
                        text = "${event.message} · ${event.timeLabel}",
                        style = RipDpiThemeTokens.type.body,
                        color = RipDpiThemeTokens.colors.foreground,
                    )
                }
            }
        }
    }
}

@Composable
private fun SubscriptionServerStatus.color() =
    when (this) {
        SubscriptionServerStatus.Up -> RipDpiThemeTokens.colors.success
        SubscriptionServerStatus.Checking -> RipDpiThemeTokens.colors.warning
        SubscriptionServerStatus.Down -> RipDpiThemeTokens.colors.destructive
        SubscriptionServerStatus.Unknown -> RipDpiThemeTokens.colors.mutedForeground
    }

@Preview(showBackground = true, widthDp = 420, heightDp = 900)
@Composable
private fun SubscriptionFailoverScreenPreview() {
    RipDpiTheme {
        SubscriptionFailoverScreen(
            uiState = previewSubscriptionFailoverUiState(),
            onBack = {},
            onAddSubscription = {},
        )
    }
}

fun previewSubscriptionFailoverUiState(): SubscriptionFailoverUiState =
    SubscriptionFailoverUiState(
        summary = "server 2/4 up · switched to backup · last check 30s ago",
        lastCheck = "last check 30s ago",
        activeServerLabel = "Server 2: backup.example.net",
        subscriptionAlert =
            SubscriptionAlertUiState(
                title = "Relay pool may be stale",
                message = "Disposable VPS pool could not refresh. Cached relay entries may be stale.",
                tone = SubscriptionAlertTone.WARNING,
            ),
        servers =
            listOf(
                SubscriptionServerUiState(
                    id = "primary",
                    name = "primary.example.net",
                    endpoint = "primary.example.net:443",
                    status = SubscriptionServerStatus.Unknown,
                    positionLabel = "server 1/4",
                    detail = "available if the app switches",
                ),
                SubscriptionServerUiState(
                    id = "backup",
                    name = "backup.example.net",
                    endpoint = "backup.example.net:443",
                    status = SubscriptionServerStatus.Up,
                    positionLabel = "server 2/4",
                    detail = "current server",
                ),
                SubscriptionServerUiState(
                    id = "edge",
                    name = "edge.example.net",
                    endpoint = "edge.example.net:443",
                    status = SubscriptionServerStatus.Unknown,
                    positionLabel = "server 3/4",
                    detail = "available if the app switches",
                ),
                SubscriptionServerUiState(
                    id = "last",
                    name = "last.example.net",
                    endpoint = "last.example.net:443",
                    status = SubscriptionServerStatus.Unknown,
                    positionLabel = "server 4/4",
                    detail = "available if the app switches",
                ),
            ).toImmutableList(),
        events =
            listOf(
                SubscriptionFailoverEventUiState(
                    message = "switched to backup",
                    timeLabel = "14:02",
                ),
                SubscriptionFailoverEventUiState(
                    message = "primary server stopped answering",
                    timeLabel = "14:01",
                ),
            ).toImmutableList(),
    )
