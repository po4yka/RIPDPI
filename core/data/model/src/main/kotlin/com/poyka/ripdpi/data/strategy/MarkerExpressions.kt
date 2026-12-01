package com.poyka.ripdpi.data.strategy

import com.poyka.ripdpi.proto.AppSettings

const val DefaultSplitMarker = "1"
const val CanonicalDefaultSplitMarker = "host+1"
const val DefaultDisoobSplitMarker = "host+3"
const val DefaultFakeOffsetMarker = "0"
const val DefaultTlsRecordMarker = "0"
const val DefaultTlsRandRecFragmentCount = 4
const val DefaultTlsRandRecMinFragmentSize = 16
const val DefaultTlsRandRecMaxFragmentSize = 96
const val AdaptiveMarkerBalanced = "auto(balanced)"
const val AdaptiveMarkerHost = "auto(host)"
const val AdaptiveMarkerEndHost = "auto(endhost)"
const val AdaptiveMarkerMethod = "auto(method)"
const val AdaptiveMarkerSniExt = "auto(sniext)"

private const val MaxOffsetExpressionParts = 3

private val NumericOffsetPattern = Regex("^[+-]?\\d+$")
private val NamedOffsetPattern = Regex("^(abs|host|endhost|sld|midsld|endsld|method|extlen|echext|sniext)([+-]\\d+)?$")
private val EchOffsetPattern = Regex("^echext([+-]\\d+)?$")
private val AdaptiveOffsetPattern =
    Regex("^auto\\((balanced|host|midsld|endhost|method|sniext|extlen)\\)$", RegexOption.IGNORE_CASE)
private val AdaptiveOffsetPresetPattern =
    Regex("^auto\\((balanced|host|midsld|endhost|method|sniext|extlen)\\)$", RegexOption.IGNORE_CASE)

fun AppSettings.effectiveSplitMarker(): String =
    primaryTcpChainStep(effectiveTcpChainSteps())?.let(::normalizeTcpMarker) ?: CanonicalDefaultSplitMarker

fun AppSettings.effectiveFakeOffsetMarker(): String = fakeOffsetMarker.normalizedOrElse { fakeOffset.toString() }

fun AppSettings.effectiveTlsRecordMarker(): String =
    tlsPreludeTcpChainStep(effectiveTcpChainSteps())?.let(::normalizeTcpMarker) ?: DefaultTlsRecordMarker

fun normalizeOffsetExpression(
    value: String,
    defaultValue: String,
): String = value.trim().ifEmpty { defaultValue }

@Suppress("ReturnCount")
fun isValidOffsetExpression(value: String): Boolean {
    if (value.isBlank()) {
        return false
    }
    if (isAdaptiveOffsetExpression(value)) {
        return true
    }

    val parts = value.trim().split(':')
    if (parts.isEmpty() || parts.size > MaxOffsetExpressionParts || parts.any { it.isEmpty() }) {
        return false
    }

    if (!isValidOffsetBase(parts[0])) {
        return false
    }

    if (parts.size >= 2) {
        val repeats = parts[1].toIntOrNull() ?: return false
        if (repeats <= 0) {
            return false
        }
    }

    if (parts.size == MaxOffsetExpressionParts && parts[2].toIntOrNull() == null) {
        return false
    }

    return true
}

/** Split, OOB and Disoob accept one offset: a repeat count of 1 and no skip. */
val TcpChainStepKind.usesSingleOffset: Boolean
    get() = this == TcpChainStepKind.Split || this == TcpChainStepKind.Oob || this == TcpChainStepKind.Disoob

fun isValidSplitOffsetExpression(value: String): Boolean {
    if (!isValidOffsetExpression(value)) {
        return false
    }
    val parts = value.trim().split(':')
    return (parts.getOrNull(1)?.toIntOrNull() ?: 1) == 1 && (parts.getOrNull(2)?.toIntOrNull() ?: 0) == 0
}

fun isAdaptiveOffsetExpression(value: String): Boolean = AdaptiveOffsetPattern.matches(value.trim())

fun isValidFakeOffsetExpression(value: String): Boolean {
    if (!isValidOffsetExpression(value) || isAdaptiveOffsetExpression(value)) {
        return false
    }
    return !EchOffsetPattern.matches(value.trim().substringBefore(':'))
}

fun adaptiveOffsetPreset(value: String): String? =
    AdaptiveOffsetPresetPattern
        .matchEntire(value.trim())
        ?.groupValues
        ?.getOrNull(1)
        ?.lowercase()

fun formatOffsetExpressionLabel(value: String): String =
    when (adaptiveOffsetPreset(value)) {
        "balanced" -> "adaptive balanced"
        "host" -> "adaptive host/SNI start"
        "midsld" -> "adaptive host/SNI middle"
        "endhost" -> "adaptive host/SNI end"
        "method" -> "adaptive HTTP method"
        "sniext" -> "adaptive TLS SNI extension"
        "extlen" -> "adaptive TLS extensions length"
        else -> value
    }

private fun String.normalizedOrElse(fallback: () -> String): String = trim().ifEmpty(fallback)

private fun isValidOffsetBase(value: String): Boolean =
    NumericOffsetPattern.matches(value) || NamedOffsetPattern.matches(value)
