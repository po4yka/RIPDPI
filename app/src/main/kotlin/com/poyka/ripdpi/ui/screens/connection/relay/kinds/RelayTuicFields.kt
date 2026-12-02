package com.poyka.ripdpi.ui.screens.connection.relay.kinds

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.RelayCongestionControlBbr
import com.poyka.ripdpi.data.RelayCongestionControlCubic
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldBehavior
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayPassword
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayTuicUuid
import com.poyka.ripdpi.ui.feature.connection.relay.RelayPasswordField
import com.poyka.ripdpi.ui.screens.connection.relay.RelayKindChip
import com.poyka.ripdpi.ui.screens.connection.relay.RelayTuicActions
import com.poyka.ripdpi.ui.screens.connection.relay.validationMessage
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens

@Composable
internal fun TuicRelayFields(
    draft: ConnectionDraft,
    actions: RelayTuicActions,
    errors: Map<String, String> = emptyMap(),
) {
    RelayPasswordField(
        label = stringResource(R.string.config_relay_tuic_uuid),
        value = draft.relayTuicUuid,
        onValueChange = actions.onRelayTuicUuidChanged,
        errorText = validationMessage(errors[ConnectionFieldRelayTuicUuid]),
    )
    RelayPasswordField(
        label = stringResource(R.string.config_relay_tuic_password),
        value = draft.relayTuicPassword,
        onValueChange = actions.onRelayTuicPasswordChanged,
        errorText = validationMessage(errors[ConnectionFieldRelayPassword]),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TuicAdvancedFields(
    draft: ConnectionDraft,
    actions: RelayTuicActions,
) {
    RipDpiTextField(
        value = draft.relayTuicRootCertificatePem,
        onValueChange = actions.onRelayTuicRootCertificatePemChanged,
        decoration = RipDpiTextFieldDecoration(label = stringResource(R.string.config_relay_tuic_root_certificate)),
        behavior = RipDpiTextFieldBehavior(singleLine = false),
    )
    RipDpiTextField(
        value = draft.relayTuicAlpn,
        onValueChange = actions.onRelayTuicAlpnChanged,
        decoration = RipDpiTextFieldDecoration(label = stringResource(R.string.config_relay_tuic_alpn)),
    )
    Text(
        text = stringResource(R.string.config_relay_tuic_congestion_control),
        style = RipDpiThemeTokens.type.caption,
        color = RipDpiThemeTokens.colors.mutedForeground,
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.sm),
        verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.sm),
    ) {
        RelayKindChip(
            selectedKind = draft.relayTuicCongestionControl,
            kind = RelayCongestionControlBbr,
            labelRes = R.string.config_relay_tuic_congestion_bbr,
            onRelayKindChanged = actions.onRelayTuicCongestionControlChanged,
        )
        RelayKindChip(
            selectedKind = draft.relayTuicCongestionControl,
            kind = RelayCongestionControlCubic,
            labelRes = R.string.config_relay_tuic_congestion_cubic,
            onRelayKindChanged = actions.onRelayTuicCongestionControlChanged,
        )
    }
}
