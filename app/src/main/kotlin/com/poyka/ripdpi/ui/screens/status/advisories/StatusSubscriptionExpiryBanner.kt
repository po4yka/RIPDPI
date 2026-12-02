package com.poyka.ripdpi.ui.screens.status.advisories

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.subscription.SubscriptionExpiryStatus
import com.poyka.ripdpi.subscription.SubscriptionExpirySummaryUiState
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.state.WarningBannerTone

@Composable
internal fun subscriptionExpiryAdvisory(
    state: SubscriptionExpirySummaryUiState,
    onOpenStatus: () -> Unit,
): StatusAdvisory? {
    val item = state.attention ?: return null
    val title =
        if (state.affectedCount > 1) {
            pluralStringResource(R.plurals.subscription_home_multiple_title, state.affectedCount, state.affectedCount)
        } else {
            when (item.status) {
                SubscriptionExpiryStatus.EXPIRING -> stringResource(R.string.subscription_home_expiring_title)

                SubscriptionExpiryStatus.EXPIRED -> stringResource(R.string.subscription_home_expired_title)

                SubscriptionExpiryStatus.INVALIDATED -> stringResource(R.string.subscription_home_invalidated_title)

                SubscriptionExpiryStatus.ACTIVE,
                SubscriptionExpiryStatus.UNKNOWN,
                -> ""
            }
        }
    val message =
        when (item.status) {
            SubscriptionExpiryStatus.EXPIRING -> {
                val days = (item.daysRemaining ?: 0L).toInt()
                pluralStringResource(R.plurals.subscription_home_expiring_body, days, item.groupName, days)
            }

            SubscriptionExpiryStatus.EXPIRED -> {
                stringResource(R.string.subscription_home_expired_body, item.groupName)
            }

            SubscriptionExpiryStatus.INVALIDATED -> {
                stringResource(R.string.subscription_home_invalidated_body, item.groupName)
            }

            SubscriptionExpiryStatus.ACTIVE,
            SubscriptionExpiryStatus.UNKNOWN,
            -> {
                ""
            }
        }
    val expiring = item.status == SubscriptionExpiryStatus.EXPIRING
    return StatusAdvisory(
        title = title,
        message = message,
        // A subscription still counting down can wait; one that already lapsed or
        // was invalidated has taken the exit away.
        severity = if (expiring) StatusAdvisorySeverity.Warning else StatusAdvisorySeverity.Error,
        presentation = StatusAdvisoryPresentation.Banner,
        tone = if (expiring) WarningBannerTone.Warning else WarningBannerTone.Error,
        actionLabel = stringResource(R.string.settings_permission_action_review),
        onClick = onOpenStatus,
        testTag = RipDpiTestTags.StatusSubscriptionExpiryBanner,
    )
}

/** The advisory on its own, for the test that exercises it in isolation. */
@Composable
internal fun StatusSubscriptionExpiryBanner(
    state: SubscriptionExpirySummaryUiState,
    onOpenStatus: () -> Unit,
) {
    subscriptionExpiryAdvisory(state, onOpenStatus)?.let { AdvisoryBanner(it) }
}
