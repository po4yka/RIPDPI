package com.poyka.ripdpi.data.network

import com.poyka.ripdpi.data.dns.ActiveDnsSettings
import com.poyka.ripdpi.data.dns.EncryptedDnsConfigInput
import com.poyka.ripdpi.data.dns.activeDnsSettings
import com.poyka.ripdpi.data.dns.normalizeDnsBootstrapIps
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import java.security.MessageDigest
import java.util.Locale

const val RememberedNetworkPolicyStatusObserved = "observed"
const val RememberedNetworkPolicyStatusValidated = "validated"
const val RememberedNetworkPolicyStatusSuppressed = "suppressed"
const val RememberedNetworkPolicyProofDurationMs = 60_000L
const val RememberedNetworkPolicyProofTransferBytes = 256L * 1024L

// A validated policy is replayed for this long after the probe that validated it. Past it the network has no
// validated match, so automatic probing measures it again on the next handover instead of replaying a winner
// that DPI may have learned to block. Session time and traffic never extend it.
const val RememberedNetworkPolicyMaxValidatedAgeMs = 7L * 24L * 60L * 60L * 1_000L
const val RememberedNetworkPolicyRetentionLimit = 64

@Serializable
enum class RememberedNetworkPolicySource(
    val storageValue: String,
) {
    MANUAL_SESSION("manual_session"),
    AUTOMATIC_PROBING_BACKGROUND("automatic_probing_background"),
    AUTOMATIC_PROBING_MANUAL("automatic_probing_manual"),
    AUTOMATIC_AUDIT_MANUAL("automatic_audit_manual"),
    STRATEGY_PROBE_MANUAL("strategy_probe_manual"),
    UNKNOWN("unknown"),
    ;

    fun encodeStorageValue(): String {
        require(this != UNKNOWN) { "UNKNOWN remembered policy source must not be persisted" }
        return storageValue
    }

    companion object {
        fun fromStorageValue(value: String?): RememberedNetworkPolicySource {
            val normalized = value?.trim()?.lowercase(Locale.US).orEmpty()
            return entries.firstOrNull { it.storageValue == normalized } ?: UNKNOWN
        }
    }
}

@Serializable
data class WifiNetworkIdentityTuple(
    val ssid: String = "unknown",
    val bssid: String = "unknown",
    val gateway: String = "unknown",
)

@Serializable
data class CellularNetworkIdentityTuple(
    val operatorCode: String = "unknown",
    val simOperatorCode: String = "unknown",
    val carrierId: Int? = null,
    val dataNetworkType: String = "unknown",
    val roaming: Boolean? = null,
)

@Serializable
data class NetworkFingerprint(
    val transport: String,
    val networkValidated: Boolean,
    val captivePortalDetected: Boolean,
    val privateDnsMode: String,
    val dnsServers: List<String>,
    val wifi: WifiNetworkIdentityTuple? = null,
    val cellular: CellularNetworkIdentityTuple? = null,
    val metered: Boolean = false,
    /** Ephemeral binder-issued underlay snapshot token; excluded from persistence and scope hashing. */
    @Transient val directDnsUnderlayGeneration: Long? = null,
    /** Selected physical callback semantics; never persisted or included in the remembered-network key. */
    @Transient val physicalNetworkSignature: String? = null,
    /** Selected physical route identity for runtime reuse. Excluded from persistence and scope hashing. */
    @Transient val physicalRouteSignature: String? = null,
) {
    fun scopeKey(): String =
        canonicalParts()
            .joinToString(separator = "|")
            .encodeSha256()

    fun summary(): NetworkFingerprintSummary =
        NetworkFingerprintSummary(
            transport = transport.normalizeFingerprintValue(),
            networkState =
                when {
                    captivePortalDetected -> "captive"
                    networkValidated -> "validated"
                    else -> "unvalidated"
                },
            identityKind =
                when {
                    wifi != null -> "wifi"
                    cellular != null -> "cellular"
                    else -> transport.normalizeFingerprintValue()
                },
            privateDnsMode =
                if (privateDnsMode.normalizeFingerprintValue() == "system") {
                    "system"
                } else {
                    "custom"
                },
            dnsServerCount = dnsServers.distinct().size,
        )

    fun canonicalParts(): List<String> {
        val normalizedTransport = transport.normalizeFingerprintValue()
        val normalizedDns =
            dnsServers
                .map(String::normalizeFingerprintValue)
                .filter(String::isNotBlank)
                .sorted()
        val identity =
            when {
                wifi != null -> {
                    listOf(
                        "wifi",
                        wifi.ssid.normalizeFingerprintValue(),
                        wifi.bssid.normalizeFingerprintValue(),
                        wifi.gateway.normalizeFingerprintValue(),
                    )
                }

                cellular != null -> {
                    listOf(
                        "cellular",
                        cellular.operatorCode.normalizeFingerprintValue(),
                        cellular.simOperatorCode.normalizeFingerprintValue(),
                        cellular.carrierId?.toString().orEmpty(),
                        cellular.dataNetworkType.normalizeFingerprintValue(),
                        cellular.roaming?.toString().orEmpty(),
                    )
                }

                else -> {
                    listOf(
                        "other",
                        normalizedTransport,
                        normalizedDns.joinToString(","),
                        privateDnsMode.normalizeFingerprintValue(),
                    )
                }
            }
        return buildList {
            add(normalizedTransport)
            add(networkValidated.toString())
            add(captivePortalDetected.toString())
            add(privateDnsMode.normalizeFingerprintValue())
            add(normalizedDns.joinToString(","))
            addAll(identity)
        }
    }
}

@Serializable
data class NetworkFingerprintSummary(
    val transport: String,
    val networkState: String,
    val identityKind: String,
    val privateDnsMode: String,
    val dnsServerCount: Int,
)

fun NetworkFingerprintSummary.displayLabel(): String =
    listOf(
        identityKind.replaceFirstChar { it.titlecase(Locale.US) },
        networkState.replaceFirstChar { it.titlecase(Locale.US) },
        "DNS ${dnsServerCount.coerceAtLeast(0)}",
        if (privateDnsMode == "custom") "Private DNS" else null,
    ).filterNotNull().joinToString(" · ")

@Serializable
data class VpnDnsPolicyJson(
    val mode: String,
    val providerId: String,
    val dnsIp: String,
    val encryptedDnsProtocol: String = "",
    val encryptedDnsHost: String = "",
    val encryptedDnsPort: Int = 0,
    val encryptedDnsTlsServerName: String = "",
    val encryptedDnsBootstrapIps: List<String> = emptyList(),
    val encryptedDnsDohUrl: String = "",
    val encryptedDnsDnscryptProviderName: String = "",
    val encryptedDnsDnscryptPublicKey: String = "",
)

fun ActiveDnsSettings.toVpnDnsPolicyJson(): VpnDnsPolicyJson =
    VpnDnsPolicyJson(
        mode = mode,
        providerId = providerId,
        dnsIp = dnsIp,
        encryptedDnsProtocol = encryptedDnsProtocol,
        encryptedDnsHost = encryptedDnsHost,
        encryptedDnsPort = encryptedDnsPort,
        encryptedDnsTlsServerName = encryptedDnsTlsServerName,
        encryptedDnsBootstrapIps = normalizeDnsBootstrapIps(encryptedDnsBootstrapIps),
        encryptedDnsDohUrl = encryptedDnsDohUrl,
        encryptedDnsDnscryptProviderName = encryptedDnsDnscryptProviderName,
        encryptedDnsDnscryptPublicKey = encryptedDnsDnscryptPublicKey,
    )

fun VpnDnsPolicyJson.toActiveDnsSettings(): ActiveDnsSettings =
    activeDnsSettings(
        dnsMode = mode,
        dnsProviderId = providerId,
        dnsIp = dnsIp,
        encryptedDns =
            EncryptedDnsConfigInput(
                protocol = encryptedDnsProtocol,
                host = encryptedDnsHost,
                port = encryptedDnsPort,
                tlsServerName = encryptedDnsTlsServerName,
                bootstrapIps = normalizeDnsBootstrapIps(encryptedDnsBootstrapIps),
                dohUrl = encryptedDnsDohUrl,
                dnscryptProviderName = encryptedDnsDnscryptProviderName,
                dnscryptPublicKey = encryptedDnsDnscryptPublicKey,
            ),
    )

@Serializable
data class RememberedNetworkPolicyJson(
    val fingerprintHash: String,
    val mode: String,
    val summary: NetworkFingerprintSummary,
    val proxyConfigJson: String,
    val vpnDnsPolicy: VpnDnsPolicyJson? = null,
    val strategySignatureJson: String? = null,
    val winningTcpStrategyFamily: String? = null,
    val winningQuicStrategyFamily: String? = null,
    val winningDnsStrategyFamily: String? = null,
    val connectionConcurrencyPolicy: RememberedConnectionConcurrencyPolicyJson? = null,
)

@Serializable
data class RememberedConnectionConcurrencyPolicyJson(
    val classifierVersion: String = "connection_concurrency_v1",
    val selectedProfileId: String,
    val perProfileCaps: Map<String, Int> = emptyMap(),
)

private fun String.normalizeFingerprintValue(): String = trim().lowercase(Locale.US)

private fun String.encodeSha256(): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(toByteArray())
    return bytes.toHexString()
}
