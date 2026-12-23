package com.poyka.ripdpi.ui.screens.connection.relay

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.components.inputs.ParameterHelp
import com.poyka.ripdpi.ui.feature.connection.ConnectionPresetKind
import com.poyka.ripdpi.ui.feature.connection.ConnectionUiState

@Composable
private fun invalidMessage(
    errorKey: String,
    help: ParameterHelp?,
): String =
    stringResource(
        if (errorKey == "invalid_range") {
            R.string.relay_finalmask_range_error
        } else {
            help?.format ?: R.string.field_error_invalid
        },
    )

@Composable
internal fun validationMessage(
    errorKey: String?,
    help: ParameterHelp? = null,
): String? =
    when (errorKey) {
        "invalid_dns_ip" -> stringResource(R.string.config_error_invalid_dns)
        "invalid_proxy_ip" -> stringResource(R.string.config_error_invalid_proxy_ip)
        "invalid_port" -> stringResource(R.string.config_error_invalid_port)
        "out_of_range" -> stringResource(R.string.config_error_out_of_range)
        "invalid_chain" -> stringResource(R.string.config_error_invalid_chain)
        "required" -> stringResource(R.string.config_error_required)
        "taken" -> stringResource(R.string.config_relay_profile_id_taken)
        "unsupported" -> stringResource(R.string.config_error_unsupported)
        "invalid", "invalid_range" -> invalidMessage(errorKey, help)
        "conflict_vless_transport" -> conflictMessage(R.string.config_relay_vless_transport)
        "conflict_realm" -> conflictMessage(R.string.config_relay_hysteria_realm)
        "conflict_udp" -> conflictMessage(R.string.config_relay_udp)
        "same_hop" -> stringResource(R.string.config_relay_chain_error_same_hop)
        "invalid_headers" -> stringResource(R.string.config_relay_naive_extra_headers_error_invalid)
        "reserved_header" -> stringResource(R.string.config_relay_naive_extra_headers_error_reserved)
        "invalid_pin" -> stringResource(R.string.config_relay_naive_server_pin_error_invalid)
        "absolute_path" -> stringResource(R.string.config_relay_naive_path_error_absolute)
        else -> null
    }

internal fun editorPresetKind(uiState: ConnectionUiState): ConnectionPresetKind =
    uiState.editingPreset?.kind ?: ConnectionPresetKind.Custom

@Composable
private fun conflictMessage(otherFieldLabel: Int): String =
    stringResource(R.string.config_error_conflicts_with, stringResource(otherFieldLabel))
