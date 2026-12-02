package com.poyka.ripdpi.ui.screens.diagnostics.logs

import com.poyka.ripdpi.ui.feature.logs.LogSeverity
import com.poyka.ripdpi.ui.feature.logs.LogSubsystem
import com.poyka.ripdpi.ui.testing.RipDpiTestTags

internal val RipDpiTestTags.logsSubsystemFilter: (LogSubsystem) -> String
    get() = { type -> "logs-subsystem-${sanitize(type.name)}" }

internal val RipDpiTestTags.logsSeverityFilter: (LogSeverity) -> String
    get() = { severity -> "logs-severity-${sanitize(severity.name)}" }
