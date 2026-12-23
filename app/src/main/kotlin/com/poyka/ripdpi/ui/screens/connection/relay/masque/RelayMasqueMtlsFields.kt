package com.poyka.ripdpi.ui.screens.connection.relay.masque

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.inputs.RipDpiConfigTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayMasqueClientCertificate
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayMasqueClientKey
import com.poyka.ripdpi.ui.feature.connection.relay.RelayPasswordField
import com.poyka.ripdpi.ui.screens.connection.relay.RelayMasqueActions
import com.poyka.ripdpi.ui.screens.connection.relay.validationMessage
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MasqueCloudflareMtlsFields(
    draft: ConnectionDraft,
    actions: RelayMasqueActions,
    errors: Map<String, String>,
) {
    val spacing = RipDpiThemeTokens.spacing
    RipDpiConfigTextField(
        value = draft.relayMasqueClientCertificateChainPem,
        onValueChange = actions.onRelayMasqueClientCertificateChainPemChanged,
        decoration =
            RipDpiTextFieldDecoration(
                label = stringResource(R.string.config_relay_masque_client_certificate_chain),
                helperText = stringResource(R.string.config_relay_masque_client_certificate_chain_helper),
                errorText = validationMessage(errors[ConnectionFieldRelayMasqueClientCertificate]),
            ),
        multiline = true,
    )
    RelayPasswordField(
        label = stringResource(R.string.config_relay_masque_client_private_key),
        value = draft.relayMasqueClientPrivateKeyPem,
        onValueChange = actions.onRelayMasqueClientPrivateKeyPemChanged,
        errorText = validationMessage(errors[ConnectionFieldRelayMasqueClientKey]),
        helperText = stringResource(R.string.config_relay_masque_client_private_key_helper),
    )
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        RipDpiButton(
            text = stringResource(R.string.config_relay_masque_import_certificate_chain),
            onClick = actions.onRelayMasqueImportCertificateChainClicked,
            variant = RipDpiButtonVariant.Outline,
        )
        RipDpiButton(
            text = stringResource(R.string.config_relay_masque_import_private_key),
            onClick = actions.onRelayMasqueImportPrivateKeyClicked,
            variant = RipDpiButtonVariant.Outline,
        )
    }
    RipDpiButton(
        text = stringResource(R.string.config_relay_masque_import_pkcs12),
        onClick = actions.onRelayMasqueImportPkcs12Clicked,
        modifier = Modifier.fillMaxWidth(),
        variant = RipDpiButtonVariant.Outline,
    )
}
