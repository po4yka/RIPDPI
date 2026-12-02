package com.poyka.ripdpi.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.ui.components.navigation.RipDpiNavigationItem
import com.poyka.ripdpi.ui.components.navigation.RipDpiNavigationSuiteScaffold
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.bottomNav
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import kotlinx.collections.immutable.toImmutableList

/** Shows [Route.topLevel] in the adaptive navigation suite; no navigation shows when [selectedRoute] is null. */
@Composable
internal fun TopLevelNavigationScaffold(
    selectedRoute: Route?,
    onNavigate: (Route) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val labels = Route.topLevel.map { destination -> stringResource(destination.titleRes) }
    val items =
        remember(selectedRoute, labels, onNavigate) {
            Route.topLevel
                .mapIndexed { index, destination ->
                    RipDpiNavigationItem(
                        label = labels[index],
                        icon = requireNotNull(destination.icon),
                        selected = destination == selectedRoute,
                        testTag = RipDpiTestTags.bottomNav(destination),
                        onClick = { onNavigate(destination) },
                    )
                }.toImmutableList()
        }
    RipDpiNavigationSuiteScaffold(
        items = items,
        modifier = modifier,
        showNavigation = selectedRoute != null,
        content = content,
    )
}

/** The tab to show selected: the current one, or the previous one while a transition between two screens runs. */
internal fun heldTopLevel(
    selected: Route?,
    previousTab: Route?,
    transitioning: Boolean,
): Route? = selected ?: previousTab.takeIf { transitioning }
