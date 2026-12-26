package com.poyka.ripdpi.ui.components.scaffold

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.poyka.ripdpi.ui.components.foundation.LocalRipDpiContentViewportHeight
import com.poyka.ripdpi.ui.components.foundation.RipDpiComponentPreview
import com.poyka.ripdpi.ui.components.navigation.RipDpiTopAppBar
import com.poyka.ripdpi.ui.testing.ripDpiAutomationTreeRoot
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiStroke
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.style.ripDpiScreenBackground

enum class RipDpiScaffoldWidth {
    Content,
    Form,
}

/**
 * A top bar that carries actions such as Save stays pinned so the action never scrolls away with the
 * content; a bar without actions hides on scroll.
 */
@Composable
fun rememberTopBarScrollBehavior(hasActions: Boolean): TopAppBarScrollBehavior =
    if (hasActions) TopAppBarDefaults.pinnedScrollBehavior() else TopAppBarDefaults.enterAlwaysScrollBehavior()

@Composable
fun RipDpiScreenScaffold(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    scrollBehavior: TopAppBarScrollBehavior? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    val colors = RipDpiThemeTokens.colors
    val scrollModifier = scrollBehavior?.let { Modifier.nestedScroll(it.nestedScrollConnection) } ?: Modifier

    Scaffold(
        modifier = modifier.then(scrollModifier).ripDpiAutomationTreeRoot(),
        containerColor = colors.background,
        topBar = topBar,
        snackbarHost = snackbarHost,
        bottomBar = bottomBar,
        content = content,
    )
}

@Composable
fun RipDpiContentScreenScaffold(
    title: String,
    modifier: Modifier = Modifier,
    navigationIcon: ImageVector? = null,
    onNavigationClick: (() -> Unit)? = null,
    navigationContentDescription: String? = null,
    contentWidth: RipDpiScaffoldWidth = RipDpiScaffoldWidth.Content,
    actions: (@Composable RowScope.() -> Unit)? = null,
    itemGap: Dp = RipDpiThemeTokens.layout.sectionGap,
    scrollState: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val layout = RipDpiThemeTokens.layout
    val spacing = RipDpiThemeTokens.spacing
    val topBarScrollBehavior = rememberTopBarScrollBehavior(hasActions = actions != null)

    RipDpiScreenScaffold(
        modifier = modifier,
        scrollBehavior = topBarScrollBehavior,
        topBar = {
            RipDpiTopAppBar(
                scrollBehavior = topBarScrollBehavior,
                title = title,
                navigationIcon = navigationIcon,
                onNavigationClick = onNavigationClick,
                navigationContentDescription = navigationContentDescription,
                actions = actions,
                contentMaxWidth = ripDpiScaffoldMaxWidth(contentWidth),
            )
        },
    ) { innerPadding ->
        BoxWithConstraints(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .ripDpiScreenBackground(),
            contentAlignment = Alignment.TopCenter,
        ) {
            val verticalPadding = spacing.sm + spacing.xl
            CompositionLocalProvider(LocalRipDpiContentViewportHeight provides maxHeight - verticalPadding) {
                Column(
                    modifier =
                        Modifier
                            .widthIn(max = ripDpiScaffoldMaxWidth(contentWidth))
                            .fillMaxWidth()
                            .verticalScroll(scrollState)
                            .padding(
                                start = layout.horizontalPadding,
                                top = spacing.sm,
                                end = layout.horizontalPadding,
                                bottom = spacing.xl,
                            ),
                    verticalArrangement = Arrangement.spacedBy(itemGap),
                    content = content,
                )
            }
        }
    }
}

@Composable
fun RipDpiSettingsScaffold(
    title: String,
    modifier: Modifier = Modifier,
    navigationIcon: ImageVector? = null,
    onNavigationClick: (() -> Unit)? = null,
    navigationContentDescription: String? = null,
    navigationEnabled: Boolean = true,
    actions: (@Composable RowScope.() -> Unit)? = null,
    itemGap: Dp = RipDpiThemeTokens.layout.sectionGap,
    listState: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    val layout = RipDpiThemeTokens.layout
    val spacing = RipDpiThemeTokens.spacing
    val topBarScrollBehavior = rememberTopBarScrollBehavior(hasActions = actions != null)

    RipDpiScreenScaffold(
        modifier = modifier.imePadding(),
        scrollBehavior = topBarScrollBehavior,
        topBar = {
            RipDpiTopAppBar(
                scrollBehavior = topBarScrollBehavior,
                title = title,
                navigationIcon = navigationIcon,
                onNavigationClick = onNavigationClick,
                navigationContentDescription = navigationContentDescription,
                navigationEnabled = navigationEnabled,
                actions = actions,
                contentMaxWidth = ripDpiScaffoldMaxWidth(RipDpiScaffoldWidth.Form),
            )
        },
    ) { innerPadding ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .ripDpiScreenBackground(),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                state = listState,
                modifier =
                    Modifier
                        .widthIn(max = ripDpiScaffoldMaxWidth(RipDpiScaffoldWidth.Form))
                        .fillMaxSize(),
                contentPadding =
                    PaddingValues(
                        start = layout.horizontalPadding,
                        top = spacing.sm,
                        end = layout.horizontalPadding,
                        bottom = spacing.xl,
                    ),
                verticalArrangement = Arrangement.spacedBy(itemGap),
                content = content,
            )
        }
    }
}

@Composable
fun RipDpiDashboardScaffold(
    modifier: Modifier = Modifier,
    topBar: @Composable (Dp) -> Unit,
    content: @Composable ColumnScope.(Dp) -> Unit,
) {
    val layout = RipDpiThemeTokens.layout
    val spacing = RipDpiThemeTokens.spacing
    val colors = RipDpiThemeTokens.colors
    val scrollState = rememberScrollState()

    RipDpiSupportingLayout(layout.contentMaxWidth, modifier) { pageWidth, supportingWidth ->
        RipDpiScreenScaffold(
            topBar = {
                Column {
                    topBar(pageWidth)
                    // Only separate the bar when content scrolls beneath it.
                    if (scrollState.canScrollBackward) {
                        HorizontalDivider(thickness = RipDpiStroke.Hairline, color = colors.border)
                    }
                }
            },
        ) { innerPadding ->
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .ripDpiScreenBackground(),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier =
                        Modifier
                            .widthIn(max = pageWidth)
                            .fillMaxWidth()
                            .verticalScroll(scrollState)
                            .padding(
                                start = layout.horizontalPadding,
                                top = spacing.sm,
                                end = layout.horizontalPadding,
                                bottom = spacing.xl,
                            ),
                    verticalArrangement = Arrangement.spacedBy(layout.sectionGap),
                    content = { content(supportingWidth) },
                )
            }
        }
    }
}

@Composable
fun RipDpiIntroScaffold(
    modifier: Modifier = Modifier,
    topAction: @Composable BoxScope.() -> Unit,
    footer: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val layout = RipDpiThemeTokens.layout

    Box(
        modifier =
            modifier
                .ripDpiAutomationTreeRoot()
                .fillMaxSize()
                .ripDpiScreenBackground()
                .imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        BoxWithConstraints(
            modifier =
                Modifier
                    .widthIn(max = layout.formMaxWidth)
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(horizontal = layout.horizontalPadding),
        ) {
            // Keep the footer at the bottom when there is room. Scroll the whole form when the IME takes it.
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(content = topAction)
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = layout.groupGap),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    content = content,
                )
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    content = footer,
                )
            }
        }
    }
}

/** Measure inside the navigation shell so a rail or a larger font can collapse the supporting pane. */
@Composable
internal fun RipDpiSupportingLayout(
    primaryMaxWidth: Dp,
    modifier: Modifier = Modifier,
    content: @Composable (pageWidth: Dp, supportingWidth: Dp) -> Unit,
) {
    val layout = RipDpiThemeTokens.layout
    BoxWithConstraints(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val available = maxWidth.coerceAtMost(layout.pageMaxWidth) - layout.horizontalPadding * 2
        val supporting = layout.supportingWidth(available, LocalDensity.current.fontScale)
        val pageWidth = if (supporting > 0.dp) primaryMaxWidth + layout.gutter + supporting else primaryMaxWidth
        content(pageWidth, supporting)
    }
}

@Composable
internal fun ColumnScope.RipDpiAdaptiveColumns(
    supportingWidth: Dp,
    primary: @Composable ColumnScope.() -> Unit,
    supporting: @Composable ColumnScope.() -> Unit,
) {
    val layout = RipDpiThemeTokens.layout
    if (supportingWidth > 0.dp) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(layout.gutter)) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(layout.sectionGap),
                content = primary,
            )
            Column(
                modifier = Modifier.width(supportingWidth),
                verticalArrangement = Arrangement.spacedBy(layout.sectionGap),
                content = supporting,
            )
        }
    } else {
        primary()
        supporting()
    }
}

/**
 * Keeps a screen body inside [RipDpiThemeTokens.layout]'s content width, centred, for screens that
 * lay out their own scrolling body under [RipDpiScreenScaffold].
 */
@Composable
fun RipDpiContentWidth(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = RipDpiThemeTokens.layout.contentMaxWidth).fillMaxSize()) { content() }
    }
}

@Preview(showBackground = true)
@Composable
private fun RipDpiScreenScaffoldPreview() {
    RipDpiComponentPreview {
        RipDpiScreenScaffold(
            topBar = {
                RipDpiTopAppBar(title = "Screen")
            },
        ) {
            Text(text = "Content", modifier = Modifier.padding(it))
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RipDpiSettingsScaffoldPreview() {
    RipDpiComponentPreview {
        RipDpiSettingsScaffold(
            title = "Settings",
            navigationIcon = RipDpiIcons.Back,
            onNavigationClick = {},
        ) {
            item { Text(text = "Setting row") }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RipDpiDashboardScaffoldPreview() {
    RipDpiComponentPreview {
        RipDpiDashboardScaffold(
            topBar = {
                RipDpiTopAppBar(title = "Dashboard")
            },
        ) {
            Text(text = "Dashboard content")
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RipDpiContentScreenScaffoldPreview() {
    RipDpiComponentPreview {
        RipDpiContentScreenScaffold(
            title = "Details",
            navigationIcon = RipDpiIcons.Back,
            onNavigationClick = {},
        ) {
            Text(text = "Detail content")
        }
    }
}

/**
 * Content ceiling for a scaffold body.
 *
 * Apply this *before* `fillMaxWidth()`/`fillMaxSize()` in the modifier chain.
 * A fill modifier pins `min == max` to the parent width, and `widthIn` can only
 * constrain within the range it is handed, so the cap silently evaporates when
 * it comes second — the tiers below then have no effect at any window size.
 */
@Composable
private fun ripDpiScaffoldMaxWidth(width: RipDpiScaffoldWidth) =
    when (width) {
        RipDpiScaffoldWidth.Content -> {
            RipDpiThemeTokens.layout.contentMaxWidth
        }

        RipDpiScaffoldWidth.Form -> {
            RipDpiThemeTokens.layout.formMaxWidth
        }
    }
