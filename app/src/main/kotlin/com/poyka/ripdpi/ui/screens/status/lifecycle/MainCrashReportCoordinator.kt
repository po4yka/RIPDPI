package com.poyka.ripdpi.ui.screens.status.lifecycle

import com.poyka.ripdpi.diagnostics.evidence.runtime.crash.CrashReport
import com.poyka.ripdpi.diagnostics.evidence.runtime.crash.CrashReportReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

class MainCrashReportCoordinator
    @Inject
    constructor(
        private val crashReportReader: CrashReportReader,
    ) {
        fun buildShareText(report: CrashReport): Pair<String, String> = crashReportReader.buildShareText(report)

        fun dismiss(
            scope: CoroutineScope,
            onDismissed: () -> Unit,
        ) {
            scope.launch {
                onDismissed()
                crashReportReader.delete()
            }
        }
    }
