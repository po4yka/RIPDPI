package com.poyka.ripdpi.ui.screens.diagnostics.state

import com.poyka.ripdpi.data.network.isMeasuredOn
import com.poyka.ripdpi.diagnostics.domain.DiagnosticProfile
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsJurisdictionProfileAccess
import com.poyka.ripdpi.diagnostics.domain.resolveLegalSafetyPolicy
import com.poyka.ripdpi.diagnostics.model.DiagnosticContextModel
import com.poyka.ripdpi.diagnostics.model.DiagnosticsSessionProjection
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanLaunchOrigin
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiFactorySupport
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsEventUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsProbeResultUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsStrategyProbeCandidateDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsStrategyProbeReportUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.parsePathMode
import com.poyka.ripdpi.ui.feature.diagnostics.toAutomaticProbeCalloutUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.toProbeResultUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.toProfileOptionUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.toRememberedNetworkUiModel
import com.poyka.ripdpi.ui.feature.settings.toRememberedNetworkUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.state.context.buildContextWarnings
import com.poyka.ripdpi.ui.screens.diagnostics.state.context.toNetworkSnapshotUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.state.live.deriveHealth
import com.poyka.ripdpi.ui.screens.diagnostics.state.live.toWatchList
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.finalizedMatrixResults
import com.poyka.ripdpi.ui.screens.diagnostics.state.strategy.toResolverRecommendationUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.state.strategy.toStrategyProbeReportUiModel
import javax.inject.Inject

private const val MaxOverviewWarnings = 3

internal class DiagnosticsUiInputResolver
    @Inject
    constructor(
        private val support: DiagnosticsUiFactorySupport,
    ) {
        fun resolve(
            input: DiagnosticsUiStateInput,
            eventModels: List<DiagnosticsEventUiModel>,
        ): ResolvedDiagnosticsUiInput {
            val visibleProfiles = input.visibleProfiles()
            val activeProfile = input.resolveActiveProfile(visibleProfiles)
            val latestSnapshot =
                input.snapshots
                    .firstOrNull()
                    ?.let { support.toNetworkSnapshotUiModel(it, showSensitiveDetails = false) }
            val latestContext =
                input.contexts
                    .firstOrNull { it.sessionId == null }
                    ?.context
                    ?: input.contexts.firstOrNull()?.context
            val latestCompletedSession = input.sessions.firstCompletedOrLatest()
            val latestAutomaticBackgroundSession =
                input.sessions.latestFinishedSessionForLaunchOrigin(DiagnosticsScanLaunchOrigin.AUTOMATIC_BACKGROUND)
            val latestUserInitiatedSession =
                input.sessions.latestFinishedSessionForLaunchOrigin(DiagnosticsScanLaunchOrigin.USER_INITIATED)
            val latestProfileSession = input.sessions.latestSessionForProfile(activeProfile?.id)
            val latestProfileReport = latestProfileSession?.report
            val latestStrategyProbeReport = latestProfileSession.toStrategyProbeReport(latestProfileReport)
            val sessionDetailWithVisibility =
                input.selectedSessionDetail?.copy(
                    sensitiveDetailsVisible = input.sensitiveSessionDetailsVisible,
                )

            return ResolvedDiagnosticsUiInput(
                activeProfile = activeProfile,
                visibleProfiles = visibleProfiles,
                omittedProfileCount = (input.profiles.size - visibleProfiles.size).coerceAtLeast(0),
                activeProfileRequest = activeProfile?.request,
                selectedProfileUi = activeProfile?.let(support::toProfileOptionUiModel),
                latestSnapshot = latestSnapshot,
                latestContext = latestContext,
                latestCompletedSession = latestCompletedSession,
                recentAutomaticProbe =
                    latestAutomaticBackgroundSession
                        ?.takeIf { automaticSession ->
                            latestUserInitiatedSession?.let { userSession ->
                                automaticSession.sortTimestamp() > userSession.sortTimestamp()
                            } != false
                        }?.let(support::toAutomaticProbeCalloutUiModel),
                latestProfileSession = latestProfileSession,
                latestReport = latestCompletedSession?.report,
                latestReportResults = latestProfileReport.probeResultRows(latestProfileSession),
                // Keep and save act on the current network, so another network's recommendation is not offered.
                latestResolverRecommendation =
                    latestProfileReport
                        ?.resolverRecommendation
                        ?.takeIf { isMeasuredOn(latestProfileSession.networkScopeKey, input.currentNetworkScopeKey) }
                        ?.let(support::toResolverRecommendationUiModel),
                latestStrategyProbeReport = latestStrategyProbeReport,
                currentTelemetry = input.currentTelemetry,
                health =
                    support.deriveHealth(
                        input.progress,
                        latestCompletedSession,
                        input.currentTelemetry,
                        input.nativeEvents,
                    ),
                warnings = buildWarnings(latestContext, eventModels),
                rememberedNetworkRows =
                    input.rememberedPolicies.map { policy ->
                        support.toRememberedNetworkUiModel(policy, input.activeConnectionPolicy)
                    },
                selectedSection = input.selectedSectionRequest,
                sessionDetailWithVisibility = sessionDetailWithVisibility,
                selectedStrategyProbeCandidate =
                    resolveSelectedStrategyProbeCandidate(
                        candidate = input.selectedStrategyProbeCandidate,
                        sessionDetailWithVisibility = sessionDetailWithVisibility,
                        latestStrategyProbeReport = latestStrategyProbeReport,
                    ),
            )
        }

        private fun DiagnosticsUiStateInput.resolveActiveProfile(
            visibleProfiles: List<DiagnosticProfile>,
        ): DiagnosticProfile? {
            val runningProfileId =
                progress?.sessionId?.let { sessionId ->
                    sessions.firstOrNull { it.id == sessionId }?.profileId
                }
            return visibleProfiles.firstOrNull { it.id == runningProfileId }
                ?: visibleProfiles.firstOrNull { it.id == selectedProfileId }
                ?: visibleProfiles.firstOrNull()
        }

        private fun DiagnosticsUiStateInput.visibleProfiles() =
            profiles.filter { profile ->
                // A profile whose request did not decode has no known policy, so it stays hidden.
                val access = profile.request?.resolveLegalSafetyPolicy()?.access
                access != null && access != DiagnosticsJurisdictionProfileAccess.BLOCKED
            }

        private fun DiagnosticsSessionProjection?.probeResultRows(
            latestProfileSession: DiagnosticScanSession?,
        ): List<DiagnosticsProbeResultUiModel> {
            val projectionResults = finalizedMatrixResults(this?.results.orEmpty(), this)
            return projectionResults.mapIndexed { index, result ->
                support.toProbeResultUiModel(
                    index = index,
                    pathMode = latestProfileSession?.pathMode?.let(support::parsePathMode) ?: ScanPathMode.RAW_PATH,
                    result = result,
                    reportResults = projectionResults,
                    networkScopeUnverified = this?.diagnoses?.any { it.code == "network_scope_unverified" } == true,
                )
            }
        }

        private fun buildWarnings(
            latestContext: DiagnosticContextModel?,
            eventModels: List<DiagnosticsEventUiModel>,
        ): List<DiagnosticsEventUiModel> =
            (support.buildContextWarnings(latestContext) + eventModels.toWatchList()).take(MaxOverviewWarnings)

        private fun resolveSelectedStrategyProbeCandidate(
            candidate: DiagnosticsStrategyProbeCandidateDetailUiModel?,
            sessionDetailWithVisibility: DiagnosticsSessionDetailUiModel?,
            latestStrategyProbeReport: DiagnosticsStrategyProbeReportUiModel?,
        ): DiagnosticsStrategyProbeCandidateDetailUiModel? =
            candidate?.let { selected ->
                sessionDetailWithVisibility
                    ?.strategyProbeReport
                    ?.candidateDetails
                    ?.get(selected.id)
                    ?: latestStrategyProbeReport?.candidateDetails?.get(selected.id)
                    ?: selected
            }

        // Matches the automatic archive: a running scan can hold a staged report.
        private fun List<DiagnosticScanSession>.firstCompletedOrLatest(): DiagnosticScanSession? =
            filter { it.status == "completed" && it.finishedAt != null }.maxByOrNull { it.finishedAt ?: 0L }
                ?: firstOrNull { it.report != null }
                ?: firstOrNull()

        private fun List<DiagnosticScanSession>.latestSessionForProfile(profileId: String?): DiagnosticScanSession? =
            profileId?.let { selectedId ->
                firstOrNull { it.profileId == selectedId && it.report != null }
                    ?: firstOrNull { it.profileId == selectedId }
            }

        private fun List<DiagnosticScanSession>.latestFinishedSessionForLaunchOrigin(
            launchOrigin: DiagnosticsScanLaunchOrigin,
        ): DiagnosticScanSession? =
            filter { session ->
                session.launchOrigin == launchOrigin && session.finishedAt != null
            }.maxByOrNull(DiagnosticScanSession::sortTimestamp)

        private fun DiagnosticScanSession?.toStrategyProbeReport(
            latestProfileReport: DiagnosticsSessionProjection?,
        ): DiagnosticsStrategyProbeReportUiModel? =
            latestProfileReport?.strategyProbeReport?.let { report ->
                support.toStrategyProbeReportUiModel(
                    report = report,
                    reportResults = latestProfileReport.results,
                    serviceMode = this?.serviceMode,
                    sessionId = this?.id,
                )
            }
    }

private fun DiagnosticScanSession.sortTimestamp(): Long = finishedAt ?: startedAt
