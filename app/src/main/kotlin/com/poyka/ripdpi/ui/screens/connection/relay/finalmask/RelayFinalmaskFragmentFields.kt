package com.poyka.ripdpi.ui.screens.connection.relay.finalmask

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayFinalmaskFragmentBytes
import com.poyka.ripdpi.ui.feature.connection.ConnectionUiState
import com.poyka.ripdpi.ui.feature.connection.relay.RelayNumberField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayValueField
import com.poyka.ripdpi.ui.feature.connection.relayFinalmaskFragmentBytesMax
import com.poyka.ripdpi.ui.feature.connection.relayFinalmaskFragmentBytesMin
import com.poyka.ripdpi.ui.feature.connection.relayFinalmaskFragmentPacketsMax
import com.poyka.ripdpi.ui.feature.connection.relayFinalmaskFragmentPacketsMin
import com.poyka.ripdpi.ui.screens.connection.relay.RelayFinalmaskActions
import com.poyka.ripdpi.ui.screens.connection.relay.validationMessage

@Composable
internal fun RelayFinalmaskFragmentFields(
    draft: ConnectionDraft,
    uiState: ConnectionUiState,
    actions: RelayFinalmaskActions,
) {
    val bytesError = validationMessage(uiState.validationErrors[ConnectionFieldRelayFinalmaskFragmentBytes])
    RelayNumberField(
        field =
            RelayValueField(
                label = stringResource(R.string.relay_finalmask_fragment_packets_label),
                errorText = finalmaskFieldError(uiState),
            ),
        value = draft.relayFinalmaskFragmentPackets,
        onValueChange = actions.onRelayFinalmaskFragmentPacketsChanged,
        range = relayFinalmaskFragmentPacketsMin..relayFinalmaskFragmentPacketsMax,
    )
    RelayNumberField(
        field =
            RelayValueField(
                label = stringResource(R.string.relay_finalmask_fragment_min_bytes_label),
                errorText = bytesError.takeIf { draft.relayFinalmaskFragmentMinBytes.isBlank() },
            ),
        range = relayFinalmaskFragmentBytesMin..relayFinalmaskFragmentBytesMax,
        value = draft.relayFinalmaskFragmentMinBytes,
        onValueChange = actions.onRelayFinalmaskFragmentMinBytesChanged,
    )
    RelayNumberField(
        field =
            RelayValueField(
                label = stringResource(R.string.relay_finalmask_fragment_max_bytes_label),
                errorText = bytesError.takeIf { draft.relayFinalmaskFragmentMaxBytes.isBlank() },
            ),
        range = relayFinalmaskFragmentBytesMin..relayFinalmaskFragmentBytesMax,
        value = draft.relayFinalmaskFragmentMaxBytes,
        onValueChange = actions.onRelayFinalmaskFragmentMaxBytesChanged,
    )
}
