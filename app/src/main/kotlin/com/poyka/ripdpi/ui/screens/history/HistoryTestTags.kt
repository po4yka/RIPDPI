package com.poyka.ripdpi.ui.screens.history

import com.poyka.ripdpi.ui.testing.RipDpiTestTags

internal val RipDpiTestTags.historySection: (HistorySection) -> String
    get() = { section -> "history-section-${sanitize(section.name)}" }
