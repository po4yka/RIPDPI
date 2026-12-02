package com.poyka.ripdpi.ui.screens.diagnostics.history

import com.poyka.ripdpi.ui.testing.RipDpiTestTags

internal val RipDpiTestTags.historySection: (HistorySection) -> String
    get() = { section -> "history-section-${sanitize(section.name)}" }
