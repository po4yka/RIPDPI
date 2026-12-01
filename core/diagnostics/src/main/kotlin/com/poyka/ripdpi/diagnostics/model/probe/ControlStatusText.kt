package com.poyka.ripdpi.diagnostics.model.probe

internal fun Boolean?.controlStatusText(): String =
    when (this) {
        true -> "passed"
        false -> "failed"
        null -> "unknown"
    }
