package com.poyka.ripdpi.ui.screens.diagnostics.tools.nodecheck

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.poyka.ripdpi.R
import com.poyka.ripdpi.service.check.nodecheck.NodeAddressCheckResult
import com.poyka.ripdpi.service.check.nodecheck.NodeIcmpHint
import com.poyka.ripdpi.service.check.nodecheck.NodeProbeStatus
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldBehavior
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.components.navigation.RipDpiTopAppBar
import com.poyka.ripdpi.ui.components.scaffold.RipDpiContentWidth
import com.poyka.ripdpi.ui.components.scaffold.RipDpiScreenScaffold
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.screens.diagnostics.widgets.running
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens

@Composable
fun NodeAddressCheckScreen(
    state: NodeAddressCheckUiState,
    onAddressChanged: (String) -> Unit,
    onPortChanged: (String) -> Unit,
    onServerNameChanged: (String) -> Unit,
    onRun: () -> Unit,
    onExport: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onExportContext: () -> Unit = {},
) {
    val topBarScrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    val spacing = RipDpiThemeTokens.spacing
    RipDpiScreenScaffold(
        scrollBehavior = topBarScrollBehavior,
        modifier = modifier.ripDpiTestTag(RipDpiTestTags.screen(Route.NodeAddressCheck)),
        topBar = {
            RipDpiTopAppBar(
                scrollBehavior = topBarScrollBehavior,
                title = stringResource(R.string.title_node_address_check),
                navigationIcon = RipDpiIcons.Back,
                onNavigationClick = onBack,
                navigationContentDescription = stringResource(R.string.navigation_back),
            )
        },
    ) { innerPadding ->
        RipDpiContentWidth(Modifier.padding(innerPadding)) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = RipDpiThemeTokens.layout.horizontalPadding, vertical = spacing.lg),
                verticalArrangement = Arrangement.spacedBy(spacing.md),
            ) {
                NodeAddressTargetFields(
                    state.address,
                    state.port,
                    state.serverName,
                    onAddressChanged,
                    onPortChanged,
                    onServerNameChanged,
                )
                RipDpiButton(
                    text = stringResource(R.string.node_check_run),
                    onClick = onRun,
                    enabled = state.target != null && !state.running,
                    loading = state.running,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (state.failed) {
                    Text(
                        text = stringResource(R.string.diagnostics_error_start_failed),
                        color = RipDpiThemeTokens.colors.destructive,
                    )
                }
                NodeCheckResult(state.result, state.target, onExport, onExportContext)
                NodeCheckPublicKey(publicKey = state.publicKey)
            }
        }
    }
}

@Composable
private fun NodeCheckResult(
    result: NodeAddressCheckResult?,
    target: NodeAddressCheckTarget?,
    onExport: () -> Unit,
    onExportContext: () -> Unit,
) {
    val colors = RipDpiThemeTokens.colors
    val type = RipDpiThemeTokens.type
    when (result) {
        is NodeAddressCheckResult.Attested -> {
            val probes = result.check.outcome
            RipDpiCard {
                target?.let {
                    Text(text = "${it.address} · ${it.port} · SNI ${it.serverName}", style = type.monoValue)
                }
                listOf(
                    "TCP" to probes.tcp.label(),
                    "TLS" to probes.tls.label(),
                    stringResource(R.string.diagnostics_stages_lane_transfer) to probes.bulk.label(),
                    "ICMP" to probes.icmp.label(),
                ).forEach { (stage, value) ->
                    Text(text = "$stage  ${stringResource(value)}", style = type.monoValue, color = colors.foreground)
                }
            }
            RipDpiButton(
                text = stringResource(R.string.node_check_export),
                onClick = onExport,
                variant = RipDpiButtonVariant.Outline,
                modifier = Modifier.fillMaxWidth(),
            )
            if (result.signedContext != null) {
                RipDpiButton(
                    text = stringResource(R.string.node_check_export_sni),
                    onClick = onExportContext,
                    variant = RipDpiButtonVariant.Outline,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        NodeAddressCheckResult.NoVantage -> {
            Text(
                text = stringResource(R.string.node_check_no_vantage),
                style = type.secondaryBody,
                color = colors.destructive,
            )
        }

        null -> {
            Unit
        }
    }
}

private fun NodeProbeStatus.label(): Int =
    when (this) {
        NodeProbeStatus.Pass -> R.string.diagnostics_matrix_stage_ok
        NodeProbeStatus.Fail -> R.string.diagnostics_matrix_stage_failed
        NodeProbeStatus.NotRun -> R.string.diagnostics_matrix_stage_not_run
    }

private fun NodeIcmpHint.label(): Int =
    when (this) {
        NodeIcmpHint.Reply -> R.string.diagnostics_dns_response
        NodeIcmpHint.NoReply -> R.string.diagnostics_tls_hop_outcome_silence
        NodeIcmpHint.NotRun -> R.string.diagnostics_matrix_stage_not_run
    }

@Composable
private fun NodeCheckPublicKey(publicKey: String) {
    if (publicKey.isEmpty()) return
    val colors = RipDpiThemeTokens.colors
    val type = RipDpiThemeTokens.type
    Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.xs)) {
        Text(
            text = stringResource(R.string.node_check_public_key),
            style = type.smallLabel,
            color = colors.mutedForeground,
        )
        SelectionContainer {
            Text(text = publicKey, style = type.monoValue, color = colors.foreground)
        }
    }
}

@Composable
internal fun NodeAddressTargetFields(
    address: String,
    port: String,
    serverName: String,
    onAddressChanged: (String) -> Unit,
    onPortChanged: (String) -> Unit,
    onServerNameChanged: (String) -> Unit,
) {
    RipDpiTextField(
        value = address,
        onValueChange = onAddressChanged,
        modifier = Modifier.fillMaxWidth(),
        decoration = RipDpiTextFieldDecoration(label = stringResource(R.string.node_check_address)),
        behavior =
            RipDpiTextFieldBehavior(
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            ),
    )
    RipDpiTextField(
        value = port,
        onValueChange = onPortChanged,
        modifier = Modifier.fillMaxWidth(),
        decoration = RipDpiTextFieldDecoration(label = stringResource(R.string.node_check_port)),
        behavior =
            RipDpiTextFieldBehavior(
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            ),
    )
    RipDpiTextField(
        value = serverName,
        onValueChange = onServerNameChanged,
        modifier = Modifier.fillMaxWidth(),
        decoration = RipDpiTextFieldDecoration(label = stringResource(R.string.node_check_server_name)),
        behavior =
            RipDpiTextFieldBehavior(
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            ),
    )
}
