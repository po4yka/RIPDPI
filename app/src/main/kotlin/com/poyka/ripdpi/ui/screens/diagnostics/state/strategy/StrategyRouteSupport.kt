package com.poyka.ripdpi.ui.screens.diagnostics.state.strategy

import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.diagnostics.model.strategy.BypassStrategySignature
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeCandidateSummary
import com.poyka.ripdpi.diagnostics.model.strategy.deriveBypassStrategySignature
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachDetail
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiFactorySupport
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsFieldUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsMetricUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import java.util.Locale

internal fun StringResolver.signatureRouteGroupField(signature: BypassStrategySignature): DiagnosticsFieldUiModel =
    DiagnosticsFieldUiModel(
        getString(R.string.diagnostics_field_route_group),
        signature.routeGroup ?: getString(R.string.diagnostics_local_unknown),
    )

internal fun DiagnosticsUiFactorySupport.pathShiftMetric(detail: BypassApproachDetail): DiagnosticsMetricUiModel =
    DiagnosticsMetricUiModel(
        context.getString(R.string.diagnostics_metric_route_changes),
        detail.summary.recentRuntimeHealth.routeChanges
            .toString(),
        DiagnosticsTone.Info,
    )

private fun parseServiceModeOrDefault(serviceMode: String?): Mode =
    when (serviceMode?.uppercase(Locale.US)) {
        "PROXY" -> Mode.Proxy
        "VPN" -> Mode.VPN
        else -> Mode.VPN
    }

internal fun deriveCandidateSignature(
    summary: StrategyProbeCandidateSummary,
    serviceMode: String?,
): BypassStrategySignature? =
    summary.proxyConfigJson
        ?.takeIf { it.isNotBlank() }
        ?.let { configJson ->
            deriveBypassStrategySignature(
                configJson = configJson,
                routeGroup = null,
                modeOverride = parseServiceModeOrDefault(serviceMode),
            )
        }
