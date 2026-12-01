package com.poyka.ripdpi.diagnostics.application.home.stage

import com.poyka.ripdpi.diagnostics.application.planning.BundledDiagnosticsCatalogOverrideSource
import com.poyka.ripdpi.diagnostics.export.redaction.DeveloperAnalyticsContext
import com.poyka.ripdpi.diagnostics.export.redaction.DeveloperAnalyticsPayload
import com.poyka.ripdpi.diagnostics.export.redaction.DeveloperAnalyticsSource
import com.poyka.ripdpi.diagnostics.model.home.HomeBufferbloatResult
import com.poyka.ripdpi.diagnostics.model.home.HomeDetectionStageOutcome
import com.poyka.ripdpi.diagnostics.model.home.HomeDetectionStageRunner
import com.poyka.ripdpi.diagnostics.model.home.HomeDnsCharacterization
import com.poyka.ripdpi.diagnostics.model.home.HomeNetworkCharacterSummary
import com.poyka.ripdpi.diagnostics.model.home.HomeRoutingSanitySummary

object NoopHomeAnalysisAugmentationSource : HomeAnalysisAugmentationSource {
    override suspend fun networkCharacter(): HomeNetworkCharacterSummary? = null

    override suspend fun routingSanity(): HomeRoutingSanitySummary? = null

    override suspend fun bufferbloat(): HomeBufferbloatResult? = null

    override suspend fun dnsCharacterization(): HomeDnsCharacterization? = null
}

object NoopHomeDetectionStageRunner : HomeDetectionStageRunner {
    override suspend fun run(onProgress: suspend (label: String, detail: String) -> Unit): HomeDetectionStageOutcome? =
        null
}

object NoopHomeDetectorCatalogSource : HomeDetectorCatalogSource {
    override fun snapshot(): HomeDetectorCatalogSnapshot = HomeDetectorCatalogSnapshot()
}

object NoopDeveloperAnalyticsSource : DeveloperAnalyticsSource {
    override suspend fun collect(context: DeveloperAnalyticsContext): DeveloperAnalyticsPayload =
        DeveloperAnalyticsPayload(
            notes = listOf("Developer analytics source not bound — noop payload."),
        )
}

internal object EmptyBundledDiagnosticsCatalogOverrideSource : BundledDiagnosticsCatalogOverrideSource {
    override fun readProfilesJsonOrNull(): String? = null
}
