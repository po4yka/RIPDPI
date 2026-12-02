package com.poyka.ripdpi.ui.screens.diagnostics.state.session

import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.StrategyProbeReport
import com.poyka.ripdpi.diagnostics.model.strategy.BypassStrategySignature
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiFactorySupport
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsFieldUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsStrategyProbeReportUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.state.strategy.StrategySignaturePresenter as StrategySignaturePresenterDelegate
import com.poyka.ripdpi.ui.screens.diagnostics.state.strategy.toStrategyProbeReportUiModel as toStrategyProbeReportUiModelDelegate

internal fun DiagnosticsUiFactorySupport.toStrategyProbeReportUiModel(
    report: StrategyProbeReport,
    reportResults: List<ProbeResult>,
    serviceMode: String?,
    sessionId: String? = null,
): DiagnosticsStrategyProbeReportUiModel =
    this.toStrategyProbeReportUiModelDelegate(
        report = report,
        reportResults = reportResults,
        serviceMode = serviceMode,
        sessionId = sessionId,
    )

internal class StrategySignaturePresenter(
    stringResolver: StringResolver,
) {
    private val delegate = StrategySignaturePresenterDelegate(stringResolver)

    fun fields(signature: BypassStrategySignature): List<DiagnosticsFieldUiModel> = delegate.fields(signature)
}
