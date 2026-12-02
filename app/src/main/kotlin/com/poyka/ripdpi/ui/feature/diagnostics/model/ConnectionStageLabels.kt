package com.poyka.ripdpi.ui.feature.diagnostics.model

import androidx.annotation.StringRes
import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.model.probe.ConnectionStage

@StringRes
internal fun ConnectionStage.labelResource(): Int =
    when (this) {
        ConnectionStage.DNS -> R.string.diagnostics_stages_dns
        ConnectionStage.TCP -> R.string.diagnostics_stages_tcp
        ConnectionStage.PROXY -> R.string.diagnostics_stages_proxy
        ConnectionStage.TLS -> R.string.diagnostics_stages_tls
        ConnectionStage.HTTP_HEADERS -> R.string.diagnostics_stages_headers
        ConnectionStage.FIRST_BODY_BYTE -> R.string.diagnostics_stages_first_byte
        ConnectionStage.BODY -> R.string.diagnostics_stages_body
        ConnectionStage.QUIC_HANDSHAKE -> R.string.diagnostics_http3_handshake
        ConnectionStage.QUIC_RESPONSE -> R.string.diagnostics_stages_quic_response
    }
