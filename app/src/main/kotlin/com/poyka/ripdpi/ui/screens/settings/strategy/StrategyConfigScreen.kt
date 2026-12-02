package com.poyka.ripdpi.ui.screens.settings.strategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.poyka.ripdpi.R
import com.poyka.ripdpi.service.catalog.lua.LuaAssetManager
import com.poyka.ripdpi.service.session.config.StrategyCompatibilityIssue
import com.poyka.ripdpi.service.session.config.StrategyCompatibilityMode
import com.poyka.ripdpi.service.session.config.StrategyCompatibilityReport
import com.poyka.ripdpi.service.session.config.strategyCompatibilityReport
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.chrome.RipDpiPanelHeader
import com.poyka.ripdpi.ui.components.feedback.WarningBanner
import com.poyka.ripdpi.ui.components.foundation.RipDpiControlDensity
import com.poyka.ripdpi.ui.components.indicators.RipDpiSpinner
import com.poyka.ripdpi.ui.components.inputs.RipDpiConfigTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiDropdown
import com.poyka.ripdpi.ui.components.inputs.RipDpiDropdownOption
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldBehavior
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.components.profiles.StrategyCompatibilityNotice
import com.poyka.ripdpi.ui.components.scaffold.RipDpiSettingsScaffold
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.screens.settings.advanced.handlers.ChainEditorCollapsibleDescription
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.WarningBannerTone
import kotlinx.collections.immutable.persistentListOf
import java.nio.file.InvalidPathException
import java.nio.file.Paths

private const val RecoveryActionsStackFontScale = 1.3f
private val RecoveryActionsSideBySideMinWidth = 320.dp
private val StrategyConfigActionsSideBySideMinWidth = 320.dp

internal enum class StrategyConfigSource {
    BuiltIn,
    CustomYaml,
    LuaScript,
}

internal data class StrategyConfigBanner(
    val title: String,
    val message: String,
    val tone: WarningBannerTone,
    val saved: Boolean = false,
)

internal data class StrategyConfigScreenState(
    val source: StrategyConfigSource,
    val configText: String,
    val luaPath: String,
    val luaFunction: String,
    val banner: StrategyConfigBanner?,
    val compatibilityMode: StrategyCompatibilityMode? = null,
    val conflictingCommandLine: Boolean = false,
    val isSaving: Boolean = false,
    val isHydrating: Boolean = false,
    val hasHydrationError: Boolean = false,
    val isFinalizingSave: Boolean = false,
)

@Composable
internal fun StrategyConfigScreen(
    state: StrategyConfigScreenState,
    onBack: () -> Unit,
    onSourceChanged: (StrategyConfigSource) -> Unit,
    onConfigTextChanged: (String) -> Unit,
    onLuaPathChanged: (String) -> Unit,
    onLuaFunctionChanged: (String) -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onSave: () -> Unit,
    onReload: () -> Unit,
    onValidateLua: () -> Unit,
    onRetryRecovery: () -> Unit = {},
    onDiscardRecovery: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    RipDpiSettingsScaffold(
        modifier =
            modifier
                .ripDpiTestTag(RipDpiTestTags.screen(Route.StrategyConfig))
                .fillMaxSize(),
        title = stringResource(R.string.title_strategy_config),
        navigationIcon = RipDpiIcons.Back,
        onNavigationClick = onBack,
    ) {
        item(key = "strategy_config_banner") {
            state.banner?.let { banner ->
                WarningBanner(
                    title = banner.title,
                    message = banner.message,
                    tone = banner.tone,
                )
            }
        }
        when {
            state.hasHydrationError -> {
                item(key = "strategy_config_recovery") {
                    StrategyConfigRecoveryCard(
                        onRetry = onRetryRecovery,
                        onDiscard = onDiscardRecovery,
                    )
                }
            }

            state.isHydrating -> {
                item(key = "strategy_config_restoring") {
                    StrategyConfigRestoringCard()
                }
            }

            else -> {
                item(key = "strategy_config_source") {
                    StrategyConfigSourceCard(
                        state = state,
                        onSourceChanged = onSourceChanged,
                    )
                }
                item(key = "strategy_config_editor") {
                    if (state.source == StrategyConfigSource.LuaScript) {
                        LuaStrategyConfigCard(
                            state = state,
                            onLuaPathChanged = onLuaPathChanged,
                            onLuaFunctionChanged = onLuaFunctionChanged,
                            onValidateLua = onValidateLua,
                            onReload = onReload,
                            onSave = onSave,
                        )
                    } else {
                        TextStrategyConfigCard(
                            state = state,
                            onConfigTextChanged = onConfigTextChanged,
                            onImport = onImport,
                            onExport = onExport,
                            onSave = onSave,
                            onReload = onReload,
                        )
                    }
                }
                if (state.compatibilityMode != null && state.source != StrategyConfigSource.BuiltIn) {
                    item(key = "strategy_compatibility") { StrategyConfigProfileReport(state, state.compatibilityMode) }
                }
            }
        }
    }
}

@Composable
private fun StrategyConfigProfileReport(
    state: StrategyConfigScreenState,
    mode: StrategyCompatibilityMode,
) {
    if (state.source != StrategyConfigSource.LuaScript) {
        StrategyCompatibilityNotice(state.configText, mode, conflictingProfiles = state.conflictingCommandLine)
        return
    }
    if (state.luaPath.isBlank() || state.luaFunction.isBlank()) return
    val context = LocalContext.current
    key(context, state.luaPath, state.luaFunction, mode, state.conflictingCommandLine) {
        StrategyCompatibilityNotice(mode) {
            val yaml =
                luaDraftCompatibilityYaml(
                    LuaAssetManager.targetDirectory(context).path,
                    state.luaPath,
                    state.luaFunction,
                )
            if (yaml == null) {
                StrategyCompatibilityReport(issue = StrategyCompatibilityIssue.Invalid)
            } else {
                strategyCompatibilityReport(yaml, mode, conflictingProfiles = state.conflictingCommandLine)
            }
        }
    }
}

internal fun luaDraftCompatibilityYaml(
    baseDir: String,
    path: String,
    function: String,
): String? =
    try {
        val base = Paths.get(baseDir).normalize()
        val target = base.resolve(path.trim()).normalize()
        if (target == base ||
            !target.startsWith(base)
        ) {
            null
        } else {
            luaStrategyConfigYaml(function.trim(), base.relativize(target).toString())
        }
    } catch (_: InvalidPathException) {
        null
    }

@Composable
private fun StrategyConfigRestoringCard() {
    RipDpiCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RipDpiSpinner()
            Text(
                text = stringResource(R.string.strategy_config_restoring_draft),
                style = RipDpiThemeTokens.type.body,
                color = RipDpiThemeTokens.colors.foreground,
            )
        }
    }
}

@Composable
private fun StrategyConfigRecoveryCard(
    onRetry: () -> Unit,
    onDiscard: () -> Unit,
) {
    RipDpiCard {
        Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md)) {
            RipDpiPanelHeader(title = stringResource(R.string.strategy_config_restore_failed_title))
            Text(
                text = stringResource(R.string.strategy_config_restore_failed_body),
                style = RipDpiThemeTokens.type.body,
                color = RipDpiThemeTokens.colors.mutedForeground,
            )
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackActions =
                    LocalDensity.current.fontScale >= RecoveryActionsStackFontScale ||
                        maxWidth < RecoveryActionsSideBySideMinWidth
                if (stackActions) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.sm),
                    ) {
                        StrategyConfigRecoveryButtons(
                            onRetry = onRetry,
                            onDiscard = onDiscard,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.sm),
                    ) {
                        StrategyConfigRecoveryButtons(
                            onRetry = onRetry,
                            onDiscard = onDiscard,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StrategyConfigRecoveryButtons(
    onRetry: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier,
) {
    RipDpiButton(
        text = stringResource(R.string.unsaved_changes_discard),
        onClick = onDiscard,
        modifier = modifier,
        variant = RipDpiButtonVariant.Outline,
    )
    RipDpiButton(
        text = stringResource(R.string.strategy_config_restore_retry),
        onClick = onRetry,
        modifier = modifier,
    )
}

@Composable
private fun StrategyConfigSourceCard(
    state: StrategyConfigScreenState,
    onSourceChanged: (StrategyConfigSource) -> Unit,
) {
    val editingEnabled = !state.isHydrating && !state.isFinalizingSave
    RipDpiCard {
        Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md)) {
            RipDpiDropdown(
                options = rememberStrategyConfigSourceOptions(),
                selectedValue = state.source,
                onValueSelected = onSourceChanged,
                label = stringResource(R.string.strategy_config_active_path_label),
                enabled = editingEnabled,
                testTag = RipDpiTestTags.StrategyConfigSource,
            )
        }
    }
}

@Composable
private fun TextStrategyConfigCard(
    state: StrategyConfigScreenState,
    onConfigTextChanged: (String) -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onSave: () -> Unit,
    onReload: () -> Unit,
) {
    val editingEnabled = !state.isHydrating && !state.isFinalizingSave
    RipDpiCard {
        Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md)) {
            Column {
                Text(
                    text = stringResource(R.string.strategy_config_editor_label),
                    style = RipDpiThemeTokens.type.bodyEmphasis,
                    color = RipDpiThemeTokens.colors.foreground,
                )
                ChainEditorCollapsibleDescription()
            }
            RipDpiConfigTextField(
                value = state.configText,
                onValueChange = onConfigTextChanged,
                decoration =
                    RipDpiTextFieldDecoration(
                        placeholder = stringResource(R.string.config_placeholder_chain_dsl),
                        testTag = RipDpiTestTags.StrategyConfigEditor,
                    ),
                behavior =
                    RipDpiTextFieldBehavior(
                        enabled = editingEnabled,
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType = KeyboardType.Ascii,
                                imeAction = ImeAction.Done,
                            ),
                    ),
                multiline = true,
            )
            StrategyConfigActionRows(
                primaryLabel = stringResource(R.string.config_save),
                primaryIcon = null,
                onPrimary = onSave,
                primaryLoading = state.isSaving,
                secondaryLabel = stringResource(R.string.strategy_config_reload_action),
                secondaryIcon = RipDpiIcons.Refresh,
                onSecondary = onReload,
                enabled = editingEnabled,
            )
            StrategyConfigActionRows(
                primaryLabel = stringResource(R.string.config_relay_import),
                primaryVariant = RipDpiButtonVariant.Outline,
                primaryIcon = RipDpiIcons.Import,
                onPrimary = onImport,
                secondaryLabel = stringResource(R.string.strategy_config_export_action),
                secondaryIcon = RipDpiIcons.Share,
                onSecondary = onExport,
                enabled = editingEnabled,
            )
        }
    }
}

@Composable
private fun LuaStrategyConfigCard(
    state: StrategyConfigScreenState,
    onLuaPathChanged: (String) -> Unit,
    onLuaFunctionChanged: (String) -> Unit,
    onValidateLua: () -> Unit,
    onReload: () -> Unit,
    onSave: () -> Unit,
) {
    val editingEnabled = !state.isHydrating && !state.isFinalizingSave
    RipDpiCard {
        Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md)) {
            RipDpiConfigTextField(
                value = state.luaPath,
                onValueChange = onLuaPathChanged,
                decoration =
                    RipDpiTextFieldDecoration(
                        label = stringResource(R.string.strategy_config_lua_path_label),
                        placeholder = stringResource(R.string.strategy_config_lua_path_placeholder),
                        testTag = RipDpiTestTags.StrategyConfigLuaPath,
                    ),
                behavior =
                    RipDpiTextFieldBehavior(
                        enabled = editingEnabled,
                        textStyle =
                            RipDpiThemeTokens.type.monoConfig.copy(
                                textAlign = TextAlign.Start,
                                textDirection = TextDirection.Ltr,
                            ),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    ),
            )
            RipDpiConfigTextField(
                value = state.luaFunction,
                onValueChange = onLuaFunctionChanged,
                decoration =
                    RipDpiTextFieldDecoration(
                        label = stringResource(R.string.strategy_config_lua_function_label),
                        placeholder = stringResource(R.string.strategy_config_lua_function_placeholder),
                        testTag = RipDpiTestTags.StrategyConfigLuaFunction,
                    ),
                behavior =
                    RipDpiTextFieldBehavior(
                        enabled = editingEnabled,
                        textStyle =
                            RipDpiThemeTokens.type.monoConfig.copy(
                                textAlign = TextAlign.Start,
                                textDirection = TextDirection.Ltr,
                            ),
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType = KeyboardType.Ascii,
                                imeAction = ImeAction.Done,
                            ),
                    ),
            )
            StrategyConfigActionRows(
                primaryLabel = stringResource(R.string.strategy_config_validate_action),
                primaryIcon = RipDpiIcons.Check,
                onPrimary = onValidateLua,
                secondaryLabel = stringResource(R.string.strategy_config_load_action),
                secondaryIcon = RipDpiIcons.Import,
                onSecondary = onSave,
                secondaryLoading = state.isSaving,
                enabled = editingEnabled,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                RipDpiButton(
                    text = stringResource(R.string.strategy_config_reload_action),
                    onClick = onReload,
                    variant = RipDpiButtonVariant.Outline,
                    density = RipDpiControlDensity.Compact,
                    leadingIcon = RipDpiIcons.Refresh,
                    enabled = editingEnabled,
                )
            }
        }
    }
}

@Composable
private fun StrategyConfigActionRows(
    primaryLabel: String,
    primaryVariant: RipDpiButtonVariant = RipDpiButtonVariant.Primary,
    primaryIcon: androidx.compose.ui.graphics.vector.ImageVector?,
    onPrimary: () -> Unit,
    secondaryLabel: String,
    secondaryIcon: androidx.compose.ui.graphics.vector.ImageVector,
    onSecondary: () -> Unit,
    primaryLoading: Boolean = false,
    secondaryLoading: Boolean = false,
    enabled: Boolean = true,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val stackActions =
            maxWidth < StrategyConfigActionsSideBySideMinWidth * LocalDensity.current.fontScale
        if (stackActions) {
            Column(
                verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.sm),
            ) {
                StrategyConfigActionButtons(
                    primaryLabel = primaryLabel,
                    primaryVariant = primaryVariant,
                    primaryIcon = primaryIcon,
                    onPrimary = onPrimary,
                    secondaryLabel = secondaryLabel,
                    secondaryIcon = secondaryIcon,
                    onSecondary = onSecondary,
                    primaryLoading = primaryLoading,
                    secondaryLoading = secondaryLoading,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            Row(
                horizontalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.sm),
            ) {
                StrategyConfigActionButtons(
                    primaryLabel = primaryLabel,
                    primaryVariant = primaryVariant,
                    primaryIcon = primaryIcon,
                    onPrimary = onPrimary,
                    secondaryLabel = secondaryLabel,
                    secondaryIcon = secondaryIcon,
                    onSecondary = onSecondary,
                    primaryLoading = primaryLoading,
                    secondaryLoading = secondaryLoading,
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun StrategyConfigActionButtons(
    primaryLabel: String,
    primaryVariant: RipDpiButtonVariant,
    primaryIcon: androidx.compose.ui.graphics.vector.ImageVector?,
    onPrimary: () -> Unit,
    secondaryLabel: String,
    secondaryIcon: androidx.compose.ui.graphics.vector.ImageVector,
    onSecondary: () -> Unit,
    primaryLoading: Boolean,
    secondaryLoading: Boolean,
    enabled: Boolean,
    modifier: Modifier,
) {
    RipDpiButton(
        text = primaryLabel,
        onClick = onPrimary,
        modifier = modifier,
        variant = primaryVariant,
        density = RipDpiControlDensity.Compact,
        leadingIcon = primaryIcon,
        loading = primaryLoading,
        enabled = enabled,
    )
    RipDpiButton(
        text = secondaryLabel,
        onClick = onSecondary,
        modifier = modifier,
        variant = RipDpiButtonVariant.Outline,
        density = RipDpiControlDensity.Compact,
        leadingIcon = secondaryIcon,
        loading = secondaryLoading,
        enabled = enabled,
    )
}

@Composable
private fun rememberStrategyConfigSourceOptions() =
    persistentListOf(
        RipDpiDropdownOption(StrategyConfigSource.BuiltIn, stringResource(R.string.strategy_config_source_builtin)),
        RipDpiDropdownOption(StrategyConfigSource.CustomYaml, stringResource(R.string.strategy_config_source_yaml)),
        RipDpiDropdownOption(StrategyConfigSource.LuaScript, stringResource(R.string.strategy_config_source_lua)),
    )
