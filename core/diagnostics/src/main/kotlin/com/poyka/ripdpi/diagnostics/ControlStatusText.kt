package com.poyka.ripdpi.diagnostics

internal fun Boolean?.controlStatusText(): String =
    when (this) {
        true -> "passed"
        false -> "failed"
        null -> "unknown"
    }
