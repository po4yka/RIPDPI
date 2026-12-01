package com.poyka.ripdpi.diagnostics.evidence.runtime.log

import com.poyka.ripdpi.diagnostics.evidence.redaction.redactDiagnosticsLogcat
import javax.inject.Inject

class DiagnosticsLogRedactor
    @Inject
    constructor() {
        fun redactLogcat(content: String): String = redactDiagnosticsLogcat(content)
    }
