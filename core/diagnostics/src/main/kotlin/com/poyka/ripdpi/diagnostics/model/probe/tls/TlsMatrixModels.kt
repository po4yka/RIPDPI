package com.poyka.ripdpi.diagnostics.model.probe.tls

import com.poyka.ripdpi.data.network.NumericIp
import com.poyka.ripdpi.diagnostics.model.ProbeDetail
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.probe.isAsciiDnsHost
import com.poyka.ripdpi.serialization.RipDpiStrictJson
import kotlinx.serialization.Serializable

const val TlsMatrixEvidenceKey = "tlsMatrixEvidence"
const val TlsMatrixLocalKey = "tlsMatrixLocal"

@Serializable
enum class TlsMatrixCell { OK, CERTIFICATE_ERROR, CONNECT_ERROR, TLS_ERROR, TIMEOUT, NOT_RUN }

@Serializable
enum class TlsMatrixStatus { ALL_OK, NAME_PATTERN, ADDRESS_PATTERN, MIXED, INCONCLUSIVE, CANCELLED, UNSUPPORTED }

@Serializable
data class TlsMatrixEvidence(
    val cells: List<TlsMatrixCell>,
    val status: TlsMatrixStatus,
)

@Serializable
data class TlsMatrixLocal(
    val addresses: List<String>,
    val names: List<String>,
)

internal fun isValidTlsMatrixInput(
    first: String,
    second: String,
    control: String,
    test: String,
): Boolean {
    val firstIp = matrixIp(first)
    val secondIp = matrixIp(second)
    return firstIp != null && secondIp != null && firstIp != secondIp &&
        listOf(control, test).all { name ->
            isAsciiDnsHost(name) && name.substringAfterLast('.').any { it !in '0'..'9' }
        } &&
        !control.equals(test, ignoreCase = true)
}

private fun matrixIp(value: String) = NumericIp.parseAddress(value)?.takeIf { it.isIPv4 || !it.toIPv6().isIPv4Mapped }

fun parseTlsMatrixEvidence(details: List<ProbeDetail>): TlsMatrixEvidence? =
    parseTlsMatrixEvidence(details.singleOrNull { it.key == TlsMatrixEvidenceKey }?.value)

private fun parseTlsMatrixEvidence(value: String?): TlsMatrixEvidence? =
    value?.takeIf { it.length <= MaxMatrixDetailChars }?.let {
        runCatching { RipDpiStrictJson.decodeFromString<TlsMatrixEvidence>(it) }
            .getOrNull()
            ?.takeIf(TlsMatrixEvidence::isConsistent)
    }

fun parseTlsMatrixLocal(details: List<ProbeDetail>): TlsMatrixLocal? =
    details.singleOrNull { it.key == TlsMatrixLocalKey }?.value?.takeIf { it.length <= MaxMatrixDetailChars }?.let {
        runCatching { RipDpiStrictJson.decodeFromString<TlsMatrixLocal>(it) }.getOrNull()?.takeIf { local ->
            local.addresses.size == 2 && local.names.size == 2 &&
                isValidTlsMatrixInput(local.addresses[0], local.addresses[1], local.names[0], local.names[1])
        }
    }

internal fun canonicalTlsMatrixEvidence(value: String?): String? =
    parseTlsMatrixEvidence(value)?.let { RipDpiStrictJson.encodeToString(it) }

fun ProbeResult.withoutTlsMatrixScopeAuthority(): ProbeResult {
    if (probeType != TlsHopComparisonProbeType || outcome !in ScopeSensitiveTlsMatrixOutcomes) return this
    val evidence = parseTlsMatrixEvidence(details)?.copy(status = TlsMatrixStatus.INCONCLUSIVE)
    return copy(
        outcome = "tls_matrix_inconclusive",
        details =
            details.filterNot { it.key == TlsMatrixEvidenceKey } +
                listOfNotNull(evidence?.let { ProbeDetail(TlsMatrixEvidenceKey, RipDpiStrictJson.encodeToString(it)) }),
    )
}

private fun TlsMatrixEvidence.isConsistent(): Boolean =
    cells.size == MatrixCellCount && (status in NonConclusiveMatrixStatuses || status == observedStatus())

private fun TlsMatrixEvidence.observedStatus(): TlsMatrixStatus {
    if (TlsMatrixCell.CERTIFICATE_ERROR in cells || TlsMatrixCell.NOT_RUN in cells) return TlsMatrixStatus.INCONCLUSIVE
    return when (cells.map { it == TlsMatrixCell.OK }) {
        listOf(true, true, true, true) -> {
            TlsMatrixStatus.ALL_OK
        }

        listOf(false, false, false, false) -> {
            TlsMatrixStatus.INCONCLUSIVE
        }

        listOf(true, true, false, false), listOf(false, false, true, true) -> {
            TlsMatrixStatus.ADDRESS_PATTERN
        }

        listOf(true, false, true, false), listOf(false, true, false, true) -> {
            if (TlsMatrixCell.CONNECT_ERROR in cells) TlsMatrixStatus.MIXED else TlsMatrixStatus.NAME_PATTERN
        }

        else -> {
            TlsMatrixStatus.MIXED
        }
    }
}

private const val MatrixCellCount = 4
private const val MaxMatrixDetailChars = 2_048
private val NonConclusiveMatrixStatuses =
    setOf(TlsMatrixStatus.INCONCLUSIVE, TlsMatrixStatus.CANCELLED, TlsMatrixStatus.UNSUPPORTED)
private val ScopeSensitiveTlsMatrixOutcomes =
    setOf("tls_matrix_all_ok", "tls_matrix_name_pattern", "tls_matrix_address_pattern", "tls_matrix_mixed")
