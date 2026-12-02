package com.poyka.ripdpi.ui.screens.diagnostics.tools.blockcheck

import com.poyka.ripdpi.diagnostics.strategy.RankedStrategyProbeResult
import com.poyka.ripdpi.diagnostics.strategy.StrategyProbeResult
import com.poyka.ripdpi.serialization.RipDpiPrettyDefaultsJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private val BlockcheckReportJson = RipDpiPrettyDefaultsJson

internal data class BlockcheckTargetCoverage(
    val confirmed: List<RankedStrategyProbeResult>,
    val incomplete: Boolean,
)

internal fun BlockcheckUiState.targetCoverage(): BlockcheckTargetCoverage {
    val targets = domains.toSet()
    val observations =
        results.filter { it.domain in targets }.groupBy { it.strategyId }.mapValues { (_, rows) ->
            rows.groupBy { it.domain }
        }
    val confirmed =
        rankedStrategies.filter { profile ->
            val byTarget = observations[profile.strategyId].orEmpty()
            targets.isNotEmpty() && byTarget.keys == targets &&
                byTarget.values.all { attempts ->
                    attempts.all { it.success && !it.dnsTampered && it.failureKind == null }
                }
        }
    return BlockcheckTargetCoverage(confirmed, observations.values.sumOf { it.size } < totalExpectedResults)
}

fun encodeBlockcheckReport(state: BlockcheckUiState): String {
    val coverage = state.targetCoverage()
    val payload =
        JsonObject(
            mapOf(
                "state" to JsonPrimitive(state.runState.name.lowercase()),
                "domains" to JsonArray(state.domains.map(::JsonPrimitive)),
                "all_target_profiles" to JsonArray(coverage.confirmed.map(::encodeRankedStrategy)),
                "coverage_incomplete" to JsonPrimitive(coverage.incomplete),
                "diagnoses" to JsonArray(state.diagnoses.map(::encodeDiagnosis)),
                "recommended_strategy_id" to JsonPrimitive(state.recommendedStrategyId),
                "results" to JsonArray(state.results.map(::encodeProbeResult)),
                "ranked_strategies" to JsonArray(state.rankedStrategies.map(::encodeRankedStrategy)),
            ),
        )
    return BlockcheckReportJson.encodeToString(JsonObject.serializer(), payload)
}

private fun encodeDiagnosis(diagnosis: BlockcheckSiteDiagnosis): JsonObject =
    JsonObject(
        mapOf(
            "domain" to JsonPrimitive(diagnosis.domain),
            "layer" to
                JsonPrimitive(
                    diagnosis.diagnosis.layer.name
                        .lowercase(),
                ),
            "bypass_class" to
                JsonPrimitive(
                    diagnosis.diagnosis.bypassClass.name
                        .lowercase(),
                ),
            "confidence" to
                JsonPrimitive(
                    diagnosis.diagnosis.confidence.name
                        .lowercase(),
                ),
            "reason_code" to JsonPrimitive(diagnosis.diagnosis.reasonCode),
            "probe_verdict" to JsonPrimitive(diagnosis.probeVerdict),
        ),
    )

private fun encodeProbeResult(result: StrategyProbeResult): JsonObject =
    JsonObject(
        mapOf(
            "strategy_id" to JsonPrimitive(result.strategyId),
            "strategy_label" to JsonPrimitive(result.strategyLabel),
            "domain" to JsonPrimitive(result.domain),
            "success" to JsonPrimitive(result.success),
            "latency_ms" to JsonPrimitive(result.latencyMs),
            "dns_tampered" to JsonPrimitive(result.dnsTampered),
            "failure_kind" to JsonPrimitive(result.failureKind?.name),
            "error" to JsonPrimitive(result.error),
        ),
    )

private fun encodeRankedStrategy(result: RankedStrategyProbeResult): JsonObject =
    JsonObject(
        mapOf(
            "strategy_id" to JsonPrimitive(result.strategyId),
            "strategy_label" to JsonPrimitive(result.strategyLabel),
            "total" to JsonPrimitive(result.total),
            "successes" to JsonPrimitive(result.successes),
            "success_rate" to JsonPrimitive(result.successRate),
            "average_latency_ms" to JsonPrimitive(result.averageLatencyMs),
            "dns_tampered_count" to JsonPrimitive(result.dnsTamperedCount),
        ),
    )
