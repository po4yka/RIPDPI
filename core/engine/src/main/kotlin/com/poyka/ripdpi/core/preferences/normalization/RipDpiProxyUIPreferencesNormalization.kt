package com.poyka.ripdpi.core.preferences.normalization

import com.poyka.ripdpi.core.RipDpiListenConfig

internal fun normalizeListenConfig(config: RipDpiListenConfig): RipDpiListenConfig =
    config.copy(ip = config.ip.ifBlank { "127.0.0.1" })
