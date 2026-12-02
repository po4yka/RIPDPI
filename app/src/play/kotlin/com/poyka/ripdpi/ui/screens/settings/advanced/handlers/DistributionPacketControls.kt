package com.poyka.ripdpi.ui.screens.settings.advanced.handlers

import androidx.compose.runtime.Composable
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedToggleSetting

internal val editionDesyncToggleHandlers: Map<AdvancedToggleSetting, DesyncToggleHandler> = emptyMap()

@Suppress("UNUSED_PARAMETER")
@Composable
internal fun HostFakeControls(model: DesyncSectionModel) = Unit

@Suppress("UNUSED_PARAMETER")
@Composable
internal fun SeqOverlapControls(model: DesyncSectionModel) = Unit

@Suppress("UNUSED_PARAMETER")
@Composable
internal fun PacketSignatureControl(model: DesyncSectionModel) = Unit
