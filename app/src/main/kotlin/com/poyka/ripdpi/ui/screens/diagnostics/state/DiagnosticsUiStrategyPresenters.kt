package com.poyka.ripdpi.ui.screens.diagnostics.state

import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.ResolverRecommendation
import com.poyka.ripdpi.diagnostics.model.StrategyProbeReport
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiFactorySupport
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsFieldUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsMetricUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsResolverRecommendationUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsStrategyProbeCandidateDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsStrategyProbeReportPresentationUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsStrategyProbeWinningPathUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.strategy.buildStrategyProbeSummaryMetrics
import com.poyka.ripdpi.ui.screens.diagnostics.buildStrategyProbeCandidateDetails
import com.poyka.ripdpi.ui.screens.diagnostics.buildStrategyProbeReportPresentation
import com.poyka.ripdpi.ui.screens.diagnostics.toStrategyProbeFamilies
import kotlinx.collections.immutable.toImmutableList

internal class StrategyReportSummaryMapper(
    private val stringResolver: StringResolver,
) {
    fun summaryMetrics(report: StrategyProbeReport): List<DiagnosticsMetricUiModel> =
        buildStrategyProbeSummaryMetrics(report, stringResolver)

    fun families(report: StrategyProbeReport) = report.toStrategyProbeFamilies(stringResolver)
}

internal class CandidateDetailMapper {
    fun candidateDetails(
        factory: DiagnosticsUiFactorySupport,
        report: StrategyProbeReport,
        reportResults: List<ProbeResult>,
        serviceMode: String?,
        sessionId: String? = null,
    ): Map<String, DiagnosticsStrategyProbeCandidateDetailUiModel> =
        factory.buildStrategyProbeCandidateDetails(
            report = report,
            reportResults = reportResults,
            serviceMode = serviceMode,
            sessionId = sessionId,
        )
}

internal class AuditAssessmentPresenter {
    fun reportPresentation(
        factory: DiagnosticsUiFactorySupport,
        report: StrategyProbeReport,
        winningPath: DiagnosticsStrategyProbeWinningPathUiModel?,
    ): DiagnosticsStrategyProbeReportPresentationUiModel =
        factory.buildStrategyProbeReportPresentation(
            report = report,
            winningPath = winningPath,
        )
}

internal class ResolverRecommendationPresenter {
    fun toUiModel(
        recommendation: ResolverRecommendation,
        stringResolver: StringResolver,
    ): DiagnosticsResolverRecommendationUiModel =
        DiagnosticsResolverRecommendationUiModel(
            headline =
                stringResolver.getString(
                    R.string.diagnostics_resolver_switch_dns,
                    recommendation.selectedResolverId.replaceFirstChar { it.uppercase() },
                ),
            rationale = recommendation.rationale,
            fields =
                listOf(
                    DiagnosticsFieldUiModel(
                        stringResolver.getString(R.string.diagnostics_resolver_field_trigger),
                        recommendation.triggerOutcome,
                    ),
                    DiagnosticsFieldUiModel(
                        stringResolver.getString(R.string.diagnostics_resolver_field_resolver),
                        recommendation.selectedResolverId,
                    ),
                    DiagnosticsFieldUiModel(
                        stringResolver.getString(R.string.diagnostics_resolver_field_protocol),
                        recommendation.selectedProtocol.uppercase(),
                    ),
                    DiagnosticsFieldUiModel(
                        stringResolver.getString(R.string.diagnostics_resolver_field_endpoint),
                        recommendation.selectedEndpoint,
                    ),
                    DiagnosticsFieldUiModel(
                        stringResolver.getString(R.string.diagnostics_resolver_field_bootstrap),
                        recommendation.selectedBootstrapIps.joinToString().ifBlank {
                            stringResolver.getString(R.string.diagnostics_value_none)
                        },
                    ),
                ).toImmutableList(),
            appliedTemporarily = recommendation.appliedTemporarily,
        )
}

internal fun DiagnosticsUiFactorySupport.toResolverRecommendationUiModel(
    recommendation: ResolverRecommendation,
): DiagnosticsResolverRecommendationUiModel =
    ResolverRecommendationPresenter().toUiModel(recommendation = recommendation, stringResolver = context)
