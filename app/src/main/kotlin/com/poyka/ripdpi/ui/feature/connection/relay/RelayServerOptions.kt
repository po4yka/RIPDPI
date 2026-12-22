package com.poyka.ripdpi.ui.feature.connection.relay

import com.poyka.ripdpi.data.RelayCredentialRecord
import com.poyka.ripdpi.data.RelayKindAnyTls
import com.poyka.ripdpi.data.RelayKindHysteria2
import com.poyka.ripdpi.data.RelayKindMasque
import com.poyka.ripdpi.data.RelayKindSnell
import com.poyka.ripdpi.data.RelayKindVless
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.RelayMasqueTcpProtocolHttp2
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.RelayVlessTransportXhttp
import com.poyka.ripdpi.data.relay.Hysteria2PortHopping
import com.poyka.ripdpi.data.relay.RelayXhttpModeStreamUp
import com.poyka.ripdpi.data.relay.hysteria2PortHopping
import com.poyka.ripdpi.data.relay.normalizeHysteria2HopPorts
import com.poyka.ripdpi.data.relay.normalizeHysteria2PinSha256
import com.poyka.ripdpi.data.strategy.normalizeImportedTlsFingerprint
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayAnyTlsPin
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayHysteriaHopInterval
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayHysteriaHopPorts
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayHysteriaPin
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayMasqueTcpProtocol
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayVlessFingerprint
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayXhttpMaxConnections
import java.math.BigDecimal

internal val RelayXhttpConnectionsRange: IntRange = 1..4

private const val MillisDigits = 3
private val HopIntervalPattern = Regex("""(\d+(?:\.\d+)?)(?:\s*-\s*(\d+(?:\.\d+)?))?""")

internal fun ConnectionDraft.withServerOptions(
    profile: RelayProfileRecord?,
    credentials: RelayCredentialRecord?,
): ConnectionDraft =
    copy(
        relayHysteriaPinSha256 = credentials?.hysteriaPinSha256.orEmpty(),
        relayHysteriaHopPorts = profile?.hysteriaPortHopping?.ports.orEmpty(),
        relayHysteriaHopInterval = profile?.hysteriaPortHopping?.intervalSeconds().orEmpty(),
        relayAnyTlsPinSha256 = credentials?.anyTlsPinSha256.orEmpty(),
        relayVlessFingerprint = profile?.vlessFingerprint.orEmpty(),
        relayXhttpMaxConnections = profile?.xhttpMaxConnections?.toString().orEmpty(),
        relayMasqueTcpProtocol = profile?.masqueTcpProtocol ?: RelayMasqueTcpProtocolHttp2,
        relaySnellPsk = credentials?.snellPsk.orEmpty(),
        relaySnellUserKey = credentials?.snellUserKey.orEmpty(),
    )

internal fun RelayProfileRecord.withServerOptions(draft: ConnectionDraft): RelayProfileRecord =
    when (draft.relayKind) {
        RelayKindHysteria2 -> copy(hysteriaPortHopping = runCatching { draft.hysteriaPortHopping() }.getOrNull())
        RelayKindVless, RelayKindVlessReality -> copy(vlessFingerprint = draft.relayVlessFingerprint)
        RelayKindMasque -> copy(masqueTcpProtocol = draft.relayMasqueTcpProtocol)
        else -> this
    }

internal fun RelayCredentialRecord.withServerOptions(draft: ConnectionDraft): RelayCredentialRecord =
    when (draft.relayKind) {
        RelayKindHysteria2 -> {
            copy(hysteriaPinSha256 = normalizeHysteria2PinSha256(draft.relayHysteriaPinSha256))
        }

        RelayKindAnyTls -> {
            copy(anyTlsPinSha256 = normalizeHysteria2PinSha256(draft.relayAnyTlsPinSha256))
        }

        RelayKindSnell -> {
            copy(
                snellPsk = draft.relaySnellPsk.ifBlank { null },
                snellUserKey = draft.relaySnellUserKey.ifEmpty { null },
            )
        }

        else -> {
            this
        }
    }

internal fun ConnectionDraft.usesXhttpConnectionLimit(): Boolean =
    relayVlessTransport == RelayVlessTransportXhttp && relayXhttpMode == RelayXhttpModeStreamUp

internal fun ConnectionDraft.xhttpMaxConnectionsOrNull(): Int? =
    relayXhttpMaxConnections.trim().toIntOrNull()?.takeIf { usesXhttpConnectionLimit() }

internal fun ConnectionDraft.hysteriaTlsUnverified(): Boolean =
    sourceRelayCredentials?.hysteriaInsecure == true && relayHysteriaPinSha256.isBlank()

internal fun relayServerOptionErrors(draft: ConnectionDraft): Map<String, String> =
    when (draft.relayKind) {
        RelayKindHysteria2 -> {
            hysteriaOptionErrors(draft)
        }

        RelayKindAnyTls -> {
            errorsOf(ConnectionFieldRelayAnyTlsPin to pinError(draft.relayAnyTlsPinSha256))
        }

        RelayKindVless, RelayKindVlessReality -> {
            errorsOf(
                ConnectionFieldRelayVlessFingerprint to
                    "unsupported".takeIf {
                        draft.relayVlessFingerprint.isNotBlank() &&
                            normalizeImportedTlsFingerprint(draft.relayVlessFingerprint) == null
                    },
                ConnectionFieldRelayXhttpMaxConnections to
                    "out_of_range".takeIf {
                        draft.usesXhttpConnectionLimit() &&
                            draft.relayXhttpMaxConnections.isNotBlank() &&
                            draft.xhttpMaxConnectionsOrNull() !in RelayXhttpConnectionsRange
                    },
            )
        }

        RelayKindMasque -> {
            errorsOf(
                ConnectionFieldRelayMasqueTcpProtocol to
                    "unsupported".takeUnless { isSupportedMasqueTcpProtocol(draft.relayMasqueTcpProtocol) },
            )
        }

        else -> {
            emptyMap()
        }
    }

internal fun isSupportedMasqueTcpProtocol(value: String): Boolean =
    value.trim().equals(RelayMasqueTcpProtocolHttp2, ignoreCase = true)

private fun hysteriaOptionErrors(draft: ConnectionDraft): Map<String, String> {
    val hopping = draft.relayHysteriaHopPorts.isNotBlank()
    val portsValid = runCatching { normalizeHysteria2HopPorts(draft.relayHysteriaHopPorts.trim()) }.isSuccess
    val portsError =
        when {
            !hopping -> null

            !portsValid -> "invalid"

            !draft.sourceRelayProfile
                ?.hysteriaRealm
                ?.serverUrl
                .isNullOrBlank() -> "conflict_realm"

            else -> null
        }
    val intervalInvalid = hopping && portsValid && runCatching { draft.hysteriaPortHopping() }.isFailure
    return errorsOf(
        ConnectionFieldRelayHysteriaPin to pinError(draft.relayHysteriaPinSha256),
        ConnectionFieldRelayHysteriaHopPorts to portsError,
        ConnectionFieldRelayHysteriaHopInterval to "invalid".takeIf { intervalInvalid },
    )
}

private fun pinError(value: String): String? =
    "invalid_pin".takeIf { value.isNotBlank() && normalizeHysteria2PinSha256(value) == null }

private fun errorsOf(vararg fields: Pair<String, String?>): Map<String, String> =
    fields.mapNotNull { (field, error) -> error?.let { field to it } }.toMap()

private fun Hysteria2PortHopping.intervalSeconds(): String =
    listOfNotNull(intervalMillis, intervalMaxMillis).joinToString("-") { millis ->
        BigDecimal(millis).movePointLeft(MillisDigits).stripTrailingZeros().toPlainString()
    }

private fun ConnectionDraft.hysteriaPortHopping(): Hysteria2PortHopping? {
    if (relayHysteriaHopPorts.isBlank()) return null
    val interval = relayHysteriaHopInterval.trim()
    val match = HopIntervalPattern.matchEntire(interval)
    require(interval.isEmpty() || match != null) { "Invalid hop interval" }
    return hysteria2PortHopping(
        ports = relayHysteriaHopPorts.trim(),
        intervalMillis = match?.groupValues?.get(1)?.secondsToMillis(),
        intervalMaxMillis = match?.groupValues?.get(2)?.secondsToMillis(),
    )
}

private fun String.secondsToMillis(): Long? =
    takeIf { it.isNotEmpty() }?.let {
        try {
            BigDecimal(it).movePointRight(MillisDigits).longValueExact()
        } catch (error: ArithmeticException) {
            throw IllegalArgumentException("Hop interval must be whole milliseconds", error)
        }
    }
