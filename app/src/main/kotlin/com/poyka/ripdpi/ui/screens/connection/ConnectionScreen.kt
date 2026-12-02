package com.poyka.ripdpi.ui.screens.connection

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.RelayKindMieru
import com.poyka.ripdpi.data.RelayKindSsh
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.proxyimport.link.ImportPayload
import com.poyka.ripdpi.ui.components.inputs.RipDpiChip
import com.poyka.ripdpi.ui.components.inputs.RipDpiSegmentedButton
import com.poyka.ripdpi.ui.components.scaffold.RipDpiContentScreenScaffold
import com.poyka.ripdpi.ui.components.scaffold.RipDpiScaffoldWidth
import com.poyka.ripdpi.ui.feature.connection.ConnectionPreset
import com.poyka.ripdpi.ui.feature.connection.ConnectionPresetKind
import com.poyka.ripdpi.ui.feature.connection.ConnectionUiState
import com.poyka.ripdpi.ui.feature.connection.buildConfigPresets
import com.poyka.ripdpi.ui.feature.connection.newRelayPresetId
import com.poyka.ripdpi.ui.feature.connection.relayProfilePresetId
import com.poyka.ripdpi.ui.feature.connection.runtime.message
import com.poyka.ripdpi.ui.feature.connection.toConfigDraft
import com.poyka.ripdpi.ui.feature.imports.ClipboardImportNavigation
import com.poyka.ripdpi.ui.feature.imports.ClipboardImportViewModel
import com.poyka.ripdpi.ui.feature.imports.ConnectionImportMenu
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.screens.connection.profiles.SavedAwgProfilesViewModel
import com.poyka.ripdpi.ui.screens.connection.servers.AwgConfShareEffect
import com.poyka.ripdpi.ui.screens.connection.servers.ServerKey
import com.poyka.ripdpi.ui.screens.connection.servers.ServerListViewModel
import com.poyka.ripdpi.ui.screens.connection.servers.withServerActions
import com.poyka.ripdpi.ui.screens.connection.state.ConnectionRuntimeCallbacks
import com.poyka.ripdpi.ui.screens.connection.state.ConnectionRuntimeFeedback
import com.poyka.ripdpi.ui.screens.connection.state.ConnectionRuntimeIntegration
import com.poyka.ripdpi.ui.screens.connection.state.ConnectionViewModel
import com.poyka.ripdpi.ui.screens.connection.state.connectionRuntimePresentation
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.style.ripDpiScreenBackground
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

enum class ConnectionEditorTarget {
    Bypass,
    Resolver,
    SubscriptionStatus,
    SubscriptionFailover,
    ProfileUtility,
}

@androidx.compose.runtime.Stable
data class ConnectionProfileActions(
    val share: (String) -> Unit = {},
    val select: (String) -> Unit = {},
    val selectDirect: () -> Unit = {},
    val edit: (String) -> Unit = {},
    val create: (Route) -> Unit = {},
    val createRelay: (kind: String) -> Unit = {},
    val scanServer: () -> Unit = {},
    val openAwg: (id: String, needsPrivateKey: Boolean) -> Unit = { _, _ -> },
    val rename: (ServerKey, String) -> Unit = { _, _ -> },
    val duplicate: (ServerKey) -> Unit = {},
    val delete: (ServerKey) -> Unit = {},
    val dismissMessage: () -> Unit = {},
    val checkAwg: (id: String) -> Unit = {},
    val shareAwg: (id: String) -> Unit = {},
)

@Composable
fun ConnectionRoute(
    onOpenModeEditor: () -> Unit,
    onOpenLocalBypassEditor: () -> Unit,
    onOpenDnsSettings: () -> Unit,
    onRetestStrategies: () -> Unit,
    onScanServer: () -> Unit,
    onOpenRoute: (Route) -> Unit,
    modifier: Modifier = Modifier,
    route: Route = Route.Connection,
    initialPath: ConnectionPath? = null,
    viewModel: ConnectionViewModel = hiltViewModel(),
    clipboardImportViewModel: ClipboardImportViewModel = hiltViewModel(),
    onImport: (ImportPayload) -> Unit = {},
    onProfileShare: (String) -> Unit = {},
    runtimeIntegration: ConnectionRuntimeIntegration = ConnectionRuntimeIntegration(),
) {
    val awgViewModel: SavedAwgProfilesViewModel = hiltViewModel()
    val serverListViewModel: ServerListViewModel = hiltViewModel()
    AwgConfShareEffect(serverListViewModel)
    val uiState =
        viewModel.uiState
            .collectAsStateWithLifecycle()
            .value
            .copy(
                awgServers = awgViewModel.profiles.collectAsStateWithLifecycle().value,
                serverMessage = serverListViewModel.message.collectAsStateWithLifecycle().value,
            )
    val runtime = connectionRuntimePresentation(viewModel, uiState, runtimeIntegration, onRetestStrategies)
    val clipboardImportState = clipboardImportViewModel.uiState.collectAsStateWithLifecycle().value
    ClipboardImportNavigation(clipboardImportViewModel, onImport)
    val onImportFromClipboard =
        remember(clipboardImportViewModel) { clipboardImportViewModel::onImportFromClipboard }
    val onDismissClipboardError =
        remember(clipboardImportViewModel) { clipboardImportViewModel::dismissError }

    ConnectionScreen(
        uiState = runtime.uiState,
        runtimeCallbacks = runtime.callbacks,
        modifier = modifier,
        route = route,
        topBarActions = {
            ConnectionImportMenu(
                unknownContentScheme = clipboardImportState.unknownContentScheme,
                clipboardEmpty = clipboardImportState.clipboardEmpty,
                onImportFromClipboard = onImportFromClipboard,
                onDismissError = onDismissClipboardError,
                onLinkEntered = remember(clipboardImportViewModel) { clipboardImportViewModel::onLinkEntered },
            )
        },
        onModeSelected = remember(viewModel) { viewModel::selectMode },
        onPresetSelected = { preset ->
            when (preset.kind) {
                ConnectionPresetKind.Custom -> {
                    viewModel.startEditingPreset(preset.id)
                    onOpenModeEditor()
                }

                else -> {
                    viewModel.selectPreset(preset.id)
                }
            }
        },
        onOpenConfigEditor = { path ->
            openConfigEditor(path, onOpenLocalBypassEditor, onOpenDnsSettings, onOpenRoute)
        },
        onRetestStrategies = remember(viewModel) { viewModel.laneActions::toggleTest },
        onApplyLane = remember(viewModel) { viewModel.laneActions::apply },
        onPasteServerLink = clipboardImportViewModel::onImportFromClipboard,
        profileActions =
            ConnectionProfileActions(
                scanServer = onScanServer,
                share = onProfileShare,
                select = remember(viewModel) { { id -> viewModel.relayProfileSelector.select(id) } },
                selectDirect = remember(viewModel) { { viewModel.relayProfileSelector.selectDirect() } },
                create = onOpenRoute,
                createRelay = { kind ->
                    viewModel.startEditingPreset(newRelayPresetId(kind))
                    onOpenModeEditor()
                },
                edit = { profileId ->
                    openRelayProfileEditor(
                        profileId,
                        uiState.vpnProfiles.firstOrNull { it.id == profileId }?.kind,
                        viewModel,
                        onOpenRoute,
                        onOpenModeEditor,
                    )
                },
            ).withServerActions(serverListViewModel, viewModel, onOpenRoute)
                .copy(checkAwg = awgViewModel::check),
        initialPath = initialPath ?: if (viewModel.browsingRelay) ConnectionPath.Relay else ConnectionPath.Direct,
        onBrowsingRelayChange = { viewModel.browsingRelay = it },
    )
}

private fun openConfigEditor(
    path: ConnectionEditorTarget,
    onOpenLocalBypassEditor: () -> Unit,
    onOpenDnsSettings: () -> Unit,
    onOpenRoute: (Route) -> Unit,
) {
    when (path) {
        ConnectionEditorTarget.Bypass -> onOpenLocalBypassEditor()
        ConnectionEditorTarget.Resolver -> onOpenDnsSettings()
        ConnectionEditorTarget.SubscriptionStatus -> onOpenRoute(Route.SubscriptionStatus)
        ConnectionEditorTarget.SubscriptionFailover -> onOpenRoute(Route.SubscriptionFailover)
        ConnectionEditorTarget.ProfileUtility -> onOpenRoute(Route.ProfileUtility)
    }
}

private fun openRelayProfileEditor(
    profileId: String,
    kind: String?,
    viewModel: ConnectionViewModel,
    onOpenRoute: (Route) -> Unit,
    onOpenModeEditor: () -> Unit,
) {
    when (kind) {
        RelayKindMieru -> {
            onOpenRoute(Route.MieruProfileEdit(profileId))
        }

        RelayKindSsh -> {
            onOpenRoute(Route.SshProfileEdit(profileId))
        }

        else -> {
            viewModel.startEditingPreset(relayProfilePresetId(profileId))
            onOpenModeEditor()
        }
    }
}

@Suppress("LongMethod")
@Composable
fun ConnectionScreen(
    uiState: ConnectionUiState,
    onModeSelected: (Mode) -> Unit,
    onPresetSelected: (ConnectionPreset) -> Unit,
    onOpenConfigEditor: (ConnectionEditorTarget) -> Unit,
    onRetestStrategies: () -> Unit,
    onPasteServerLink: () -> Unit,
    onApplyLane: (String) -> Unit = {},
    profileActions: ConnectionProfileActions = ConnectionProfileActions(),
    modifier: Modifier = Modifier,
    route: Route = Route.Connection,
    initialPath: ConnectionPath = ConnectionPath.Direct,
    topBarActions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
    runtimeCallbacks: ConnectionRuntimeCallbacks = ConnectionRuntimeCallbacks(),
    onBrowsingRelayChange: (Boolean) -> Unit = {},
) {
    val desyncSummary = uiState.draft.chainSummary
    // An active relay always shows Relay. Browsing covers the Relay section before a profile is active.
    var browsingRelay by rememberSaveable { mutableStateOf(initialPath == ConnectionPath.Relay) }
    // Browsing ends once a relay is active, so turning that relay off later returns to Direct.
    LaunchedEffect(uiState.usesRelayPath) { if (uiState.usesRelayPath) browsingRelay = false }
    LaunchedEffect(browsingRelay) { onBrowsingRelayChange(browsingRelay) }
    val selectedPath = if (uiState.usesRelayPath || browsingRelay) ConnectionPath.Relay else ConnectionPath.Direct
    var showProfileChoices by rememberSaveable { mutableStateOf(false) }
    var showAddServer by rememberSaveable { mutableStateOf(route == Route.ConnectionAddServer) }

    RipDpiContentScreenScaffold(
        modifier =
            modifier
                .ripDpiTestTag(RipDpiTestTags.screen(route))
                .fillMaxSize()
                .ripDpiScreenBackground(),
        title = stringResource(R.string.connection_title),
        contentWidth = RipDpiScaffoldWidth.Content,
        actions = topBarActions,
    ) {
        ConnectionSavedConnectionCard(
            uiState = uiState,
            onChangeProfile = { showProfileChoices = true },
            onAddServer = { showAddServer = true },
        )
        ConnectionRuntimeFeedback(uiState, runtimeCallbacks.dismissError)
        ConnectionCliOverrideBanner(uiState)
        if (showProfileChoices) {
            ConnectionProfileChoicesSheet(
                uiState = uiState,
                onPresetSelected = onPresetSelected,
                profileActions = profileActions,
                onPasteServerLink = onPasteServerLink,
                onDismiss = { showProfileChoices = false },
            )
        }

        if (showAddServer) {
            ConnectionAddServerSheet(
                profileActions = profileActions,
                onPasteServerLink = onPasteServerLink,
                onDismiss = { showAddServer = false },
            )
        }

        ConnectionScopeSelector(selectedMode = uiState.activeMode, onModeSelected = onModeSelected)
        // The diagram is the path control, so it stays close to the section it switches.
        Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.sm)) {
            ConnectionRouteDiagram(
                state = uiState.toRouteDiagram(selectedPath),
                modifier = Modifier.ripDpiTestTag(RipDpiTestTags.ConnectionSectionNavigation),
                onPathSelected = { path ->
                    when (path) {
                        ConnectionPath.Direct -> {
                            browsingRelay = false
                            profileActions.selectDirect()
                        }

                        ConnectionPath.Relay -> {
                            val lastProfile = uiState.vpnProfiles.firstOrNull { it.id == uiState.activeRelayProfileId }
                            when {
                                uiState.activeExternalProvider != null || uiState.activeExit != null -> Unit
                                lastProfile != null -> profileActions.select(lastProfile.id)
                                !uiState.usesRelayPath -> browsingRelay = true
                            }
                        }
                    }
                },
            )

            ConnectionSelectedPathSection(
                path = selectedPath,
                uiState = uiState,
                desyncSummary = desyncSummary,
                onOpenRelaySettings = { profileActions.edit(uiState.draft.relayProfileId) },
                onChooseRelay = { showProfileChoices = true },
                onOpenConfigEditor = onOpenConfigEditor,
                onRetestStrategies = onRetestStrategies,
                onApplyLane = onApplyLane,
            )
        }
    }
}

@Composable
private fun ConnectionScopeSelector(
    selectedMode: Mode,
    onModeSelected: (Mode) -> Unit,
) {
    val modes = persistentListOf(Mode.VPN, Mode.Proxy)
    val groupLabel = stringResource(R.string.config_scope_title)
    RipDpiSegmentedButton(
        options =
            persistentListOf(
                stringResource(modeLabelRes(Mode.VPN)),
                stringResource(modeLabelRes(Mode.Proxy)),
            ),
        selectedIndex = modes.indexOf(selectedMode),
        onSelect = { onModeSelected(modes[it]) },
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics { contentDescription = groupLabel }
                .ripDpiTestTag(RipDpiTestTags.ConnectionScopeSelection),
        role = Role.RadioButton,
        optionTestTags = modes.map { RipDpiTestTags.connectionScope(it.name) }.toImmutableList(),
        quiet = true,
    )
}

@Composable
private fun ConnectionSelectedPathSection(
    path: ConnectionPath,
    uiState: ConnectionUiState,
    desyncSummary: String,
    onOpenRelaySettings: () -> Unit,
    onChooseRelay: () -> Unit,
    onOpenConfigEditor: (ConnectionEditorTarget) -> Unit,
    onRetestStrategies: () -> Unit,
    onApplyLane: (String) -> Unit,
) {
    when (path) {
        ConnectionPath.Direct -> {
            ConnectionDirectSection(
                uiState = uiState,
                desyncSummary = desyncSummary,
                onOpenDesyncSettings = { onOpenConfigEditor(ConnectionEditorTarget.Bypass) },
                onOpenDnsSettings = { onOpenConfigEditor(ConnectionEditorTarget.Resolver) },
                onRetestStrategies = onRetestStrategies,
                onApplyLane = onApplyLane,
                modifier = Modifier.ripDpiTestTag(RipDpiTestTags.ConnectionDirectSummary),
            )
        }

        ConnectionPath.Relay -> {
            ConnectionRelaySection(
                uiState = uiState,
                onOpenRelaySettings = onOpenRelaySettings,
                onChooseRelay = onChooseRelay,
                onOpenDnsSettings = { onOpenConfigEditor(ConnectionEditorTarget.Resolver) },
                onOpenSubscriptionStatus = { onOpenConfigEditor(ConnectionEditorTarget.SubscriptionStatus) },
                onOpenSubscriptionFailover = { onOpenConfigEditor(ConnectionEditorTarget.SubscriptionFailover) },
                onOpenProfileUtility = { onOpenConfigEditor(ConnectionEditorTarget.ProfileUtility) },
                modifier = Modifier.ripDpiTestTag(RipDpiTestTags.ConnectionRelaySummary),
            )
        }
    }
}

@Composable
internal fun ConnectionScopeChips(
    selectedMode: Mode,
    onModeSelected: (Mode) -> Unit,
    vpnLabel: String,
    proxyLabel: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    groupTestTag: String? = null,
) {
    val spacing = RipDpiThemeTokens.spacing

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        // The label names the group for accessibility only; the chips are self-explanatory.
        FlowRow(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .selectableGroup()
                    .semantics { label?.let { contentDescription = it } }
                    .ripDpiTestTag(groupTestTag),
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            RipDpiChip(
                text = vpnLabel,
                selected = selectedMode == Mode.VPN,
                onClick = { onModeSelected(Mode.VPN) },
                role = Role.RadioButton,
                modifier = Modifier.ripDpiTestTag(RipDpiTestTags.connectionScope(Mode.VPN.name)),
            )
            RipDpiChip(
                text = proxyLabel,
                selected = selectedMode == Mode.Proxy,
                onClick = { onModeSelected(Mode.Proxy) },
                role = Role.RadioButton,
                modifier = Modifier.ripDpiTestTag(RipDpiTestTags.connectionScope(Mode.Proxy.name)),
            )
        }
    }
}

internal fun modeLabelRes(mode: Mode): Int =
    when (mode) {
        Mode.VPN -> R.string.status_mode_vpn
        Mode.Proxy -> R.string.status_mode_proxy
    }

/** How traffic leaves the device. Scope, the traffic the app captures, is [Mode]. */
enum class ConnectionPath(
    val stableKey: String,
) {
    Direct("direct"),
    Relay("relay"),
}

internal fun pathTitleRes(path: ConnectionPath): Int =
    when (path) {
        ConnectionPath.Direct -> R.string.config_path_direct
        ConnectionPath.Relay -> R.string.config_path_relay
    }

@Preview(showBackground = true)
@Composable
private fun ConnectionScreenPreview() {
    RipDpiTheme {
        ConnectionScreen(
            uiState =
                ConnectionUiState(
                    activeMode = Mode.VPN,
                    presets = buildConfigPresets(AppSettingsSerializer.defaultValue.toConfigDraft()),
                    draft = AppSettingsSerializer.defaultValue.toConfigDraft(),
                ),
            onModeSelected = {},
            onPresetSelected = {},
            onOpenConfigEditor = {},
            onRetestStrategies = {},
            onPasteServerLink = {},
            initialPath = ConnectionPath.Direct,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ConnectionScreenDarkPreview() {
    val draft =
        AppSettingsSerializer.defaultValue.toConfigDraft().copy(
            mode = Mode.Proxy,
            proxyIp = "192.168.0.4",
            proxyPort = "1086",
            useCommandLineSettings = true,
            commandLineArgs = "--fake --split 2",
            defaultTtl = "12",
        )
    RipDpiTheme(themePreference = "dark") {
        ConnectionScreen(
            uiState =
                ConnectionUiState(
                    activeMode = draft.mode,
                    presets = buildConfigPresets(draft),
                    draft = draft,
                ),
            onModeSelected = {},
            onPresetSelected = {},
            onOpenConfigEditor = {},
            onRetestStrategies = {},
            onPasteServerLink = {},
            initialPath = ConnectionPath.Relay,
        )
    }
}

@Preview(showBackground = true, name = "ConfigScreen (loading)")
@Composable
private fun ConnectionScreenLoadingPreview() {
    RipDpiTheme {
        ConnectionScreen(
            uiState =
                ConnectionUiState(
                    activeMode = Mode.VPN,
                    presets = buildConfigPresets(AppSettingsSerializer.defaultValue.toConfigDraft()),
                    draft = AppSettingsSerializer.defaultValue.toConfigDraft(),
                    isLoading = true,
                ),
            onModeSelected = {},
            onPresetSelected = {},
            onOpenConfigEditor = {},
            onRetestStrategies = {},
            onPasteServerLink = {},
            initialPath = ConnectionPath.Direct,
        )
    }
}
