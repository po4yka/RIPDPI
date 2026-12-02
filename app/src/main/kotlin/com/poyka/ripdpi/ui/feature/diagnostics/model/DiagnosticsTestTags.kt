package com.poyka.ripdpi.ui.feature.diagnostics.model

import com.poyka.ripdpi.ui.testing.RipDpiTestTags

internal val RipDpiTestTags.diagnosticsSection: (DiagnosticsSection) -> String
    get() = { section -> "diagnostics-section-${sanitize(section.name)}" }

internal val RipDpiTestTags.diagnosticsApproachMode: (DiagnosticsApproachMode) -> String
    get() = { mode -> "diagnostics-approach-mode-${sanitize(mode.name)}" }
