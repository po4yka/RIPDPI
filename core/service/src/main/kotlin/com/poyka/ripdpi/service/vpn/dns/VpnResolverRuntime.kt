package com.poyka.ripdpi.service.vpn.dns

import com.poyka.ripdpi.data.dns.ActiveDnsSettings
import com.poyka.ripdpi.data.dns.TemporaryResolverOverride
import com.poyka.ripdpi.data.dns.activeDnsSettings
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.ServiceStartupRejectedException
import com.poyka.ripdpi.proto.AppSettings

internal data class EffectiveDnsResolution(
    val activeDns: ActiveDnsSettings,
    val override: TemporaryResolverOverride?,
    val shouldClearOverride: Boolean,
)

internal fun requireSupportedVpnDnsTransport(
    mode: Mode,
    activeDns: ActiveDnsSettings,
) {
    if (mode == Mode.VPN && activeDns.isDoq) {
        throw ServiceStartupRejectedException(
            FailureReason.NativeError("DoQ is supported only in Proxy mode"),
        )
    }
}

internal fun resolveEffectiveDns(
    settings: AppSettings,
    override: TemporaryResolverOverride?,
): EffectiveDnsResolution {
    val persistedDns = settings.activeDnsSettings()
    if (override == null) {
        return EffectiveDnsResolution(
            activeDns = persistedDns,
            override = null,
            shouldClearOverride = false,
        )
    }
    return if (override.matches(persistedDns)) {
        EffectiveDnsResolution(
            activeDns = persistedDns,
            override = null,
            shouldClearOverride = true,
        )
    } else {
        EffectiveDnsResolution(
            activeDns = override.toActiveDnsSettings(),
            override = override,
            shouldClearOverride = false,
        )
    }
}

internal fun dnsSignature(
    activeDns: ActiveDnsSettings,
    overrideReason: String?,
    destinationRoutingDigest: String = "",
    underlayLeaseGeneration: Long? = null,
): String =
    (
        listOf(
            activeDns.mode,
            activeDns.providerId,
            activeDns.dnsIp,
            activeDns.encryptedDnsProtocol,
            activeDns.encryptedDnsHost,
            activeDns.encryptedDnsPort.toString(),
            activeDns.encryptedDnsTlsServerName,
            activeDns.encryptedDnsBootstrapIps.joinToString(","),
            activeDns.encryptedDnsDohUrl,
            activeDns.encryptedDnsDnscryptProviderName,
            activeDns.encryptedDnsDnscryptPublicKey,
            activeDns.encryptedDnsOdohProxyUrl,
            activeDns.encryptedDnsOdohProxyOperatorId,
            activeDns.encryptedDnsOdohTargetHost,
            activeDns.encryptedDnsOdohTargetPath,
            activeDns.encryptedDnsOdohTargetOperatorId,
            activeDns.encryptedDnsOdohConfigSource,
            activeDns.encryptedDnsOdohConfigsHex,
            activeDns.encryptedDnsOdohConfigsRetrievedAtSecs.toString(),
            activeDns.encryptedDnsOdohConfigsTtlSecs.toString(),
            overrideReason.orEmpty(),
        ) +
            listOfNotNull(
                destinationRoutingDigest.takeIf(String::isNotEmpty),
                underlayLeaseGeneration?.toString(),
            )
    ).joinToString("|")
