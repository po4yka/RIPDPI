package com.poyka.ripdpi.ui.components.inputs

import androidx.annotation.StringRes
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.components.buttons.RipDpiIconButton
import com.poyka.ripdpi.ui.components.feedback.RipDpiBottomSheet
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens

enum class ParameterHelp(
    @param:StringRes val purpose: Int,
    @param:StringRes val format: Int? = null,
    val example: String? = null,
) {
    TlsServerName(R.string.param_help_server_name, R.string.param_format_server_name, "www.example.com"),
    RealityPublicKey(R.string.param_help_reality_public_key, R.string.param_format_key32),
    RealityShortId(R.string.param_help_reality_short_id, R.string.param_format_reality_short_id, "6ba85179e30d4fc2"),
    VlessUuid(R.string.param_help_vless_uuid, R.string.param_format_vless_uuid),
    JunkCount(R.string.param_help_junk_count, R.string.param_format_junk_count),
    JunkSize(R.string.param_help_junk_size, R.string.param_format_junk_size),
    MessagePadding(R.string.param_help_message_padding, R.string.param_format_message_padding),
    MessageHeader(R.string.param_help_message_header, R.string.param_format_message_header, "100-200"),
    SignaturePacket(R.string.param_help_signature_packet, R.string.param_format_signature_packet, "<b 0x0a1b><r 16>"),
    HeaderProtectionKey(R.string.param_help_header_protection_key, R.string.param_format_header_protection_key),
    ContentPadding(R.string.param_help_content_padding, R.string.param_format_padding_range),
    RekeyAfterTime(R.string.param_help_rekey_after_time, R.string.param_format_seconds_range),
    RekeyTimeout(R.string.param_help_rekey_timeout, R.string.param_format_seconds_range),
    RejectAfterTime(R.string.param_help_reject_after_time, R.string.param_format_seconds_range),
    KeepaliveTimeout(R.string.param_help_keepalive_timeout, R.string.param_format_seconds_range),
    MaxHandshakeAttempts(R.string.param_help_max_handshake_attempts, R.string.param_format_count_range),
    RandomTrailers(R.string.param_help_random_trailers),
    DisableCookies(R.string.param_help_disable_cookies),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParameterHelpButton(
    label: String,
    help: ParameterHelp,
) {
    var open by rememberSaveable(help) { mutableStateOf(false) }
    RipDpiIconButton(
        icon = RipDpiIcons.Info,
        contentDescription = stringResource(R.string.param_help_action, label),
        onClick = { open = true },
    )
    if (!open) return
    val type = RipDpiThemeTokens.type
    val colors = RipDpiThemeTokens.colors
    RipDpiBottomSheet(
        onDismissRequest = { open = false },
        title = label,
        message = stringResource(help.purpose),
    ) {
        help.format?.let { Text(stringResource(it), style = type.secondaryBody, color = colors.foreground) }
        help.example?.let { Text(it, style = type.monoValue, color = colors.foreground) }
        Text(stringResource(R.string.param_help_source), style = type.secondaryBody, color = colors.mutedForeground)
    }
}
