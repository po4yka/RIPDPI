package com.poyka.ripdpi.ui.screens.connection.mode

import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.platform.StringResolver

internal fun Mode.startSenderName(stringResolver: StringResolver): String =
    stringResolver.getString(
        when (this) {
            Mode.VPN -> R.string.status_mode_vpn
            Mode.Proxy -> R.string.status_mode_proxy
        },
    )
