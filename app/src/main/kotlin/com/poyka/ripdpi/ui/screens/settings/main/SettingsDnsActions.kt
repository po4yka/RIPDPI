package com.poyka.ripdpi.ui.screens.settings.main

import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.dns.DnsModeEncrypted
import com.poyka.ripdpi.data.dns.DnsModePlainUdp
import com.poyka.ripdpi.data.dns.DnsProviderCustom
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDnsCrypt
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoh
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoq
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDot
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolOdoh
import com.poyka.ripdpi.data.dns.dnsProviderById
import com.poyka.ripdpi.data.dns.normalizeDnsBootstrapIps
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.platform.AppClock
import com.poyka.ripdpi.service.lifecycle.controller.ServiceIntentArbiter
import com.poyka.ripdpi.ui.feature.settings.dns.MillisecondsPerSecond
import com.poyka.ripdpi.ui.feature.settings.dns.OdohResolverFields
import com.poyka.ripdpi.ui.feature.settings.dns.isValid
import com.poyka.ripdpi.ui.feature.settings.dns.usesTlsRoots

private const val defaultDnsPort = 443

internal class SettingsDnsActions(
    private val mutations: SettingsMutationRunner,
    private val serviceStateStore: ServiceStateStore,
    private val reconnectCoordinator: com.poyka.ripdpi.service.runtime.coordinator.RunningServiceReconnect,
    private val onReconnectFailure: (
        com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectResult.Failed,
    ) -> Unit,
    private val serviceIntentArbiter: ServiceIntentArbiter,
    private val onReconnectSuccess: () -> Unit = {},
    private val onNotice: (SettingsEffect.Notice) -> Unit = {},
    private val clock: AppClock,
) {
    fun selectBuiltInDnsProvider(providerId: String) {
        val resolver = dnsProviderById(providerId) ?: return
        updateDnsSetting(
            key = "dnsProviderId",
            value = providerId,
        ) {
            setDnsMode(DnsModeEncrypted)
            setDnsProviderId(resolver.providerId)
            setDnsIp(resolver.primaryIp)
            setEncryptedDnsProtocol(resolver.protocol)
            setEncryptedDnsHost(resolver.host)
            setEncryptedDnsPort(resolver.port)
            setEncryptedDnsTlsServerName(resolver.tlsServerName)
            clearEncryptedDnsBootstrapIps()
            addAllEncryptedDnsBootstrapIps(resolver.bootstrapIps)
            setEncryptedDnsDohUrl(resolver.dohUrl.orEmpty())
            setEncryptedDnsDnscryptProviderName(resolver.dnscryptProviderName.orEmpty())
            setEncryptedDnsDnscryptPublicKey(resolver.dnscryptPublicKey.orEmpty())
            setEncryptedDnsTlsRootsPem("")
        }
    }

    fun setPlainDnsServer(dnsIp: String) {
        updateDnsSetting(
            key = "dnsIp",
            value = dnsIp,
        ) {
            setDnsMode(DnsModePlainUdp)
            setDnsProviderId(DnsProviderCustom)
            setDnsIp(dnsIp)
            setEncryptedDnsProtocol("")
            setEncryptedDnsTlsRootsPem("")
            setEncryptedDnsHost("")
            setEncryptedDnsPort(0)
            setEncryptedDnsTlsServerName("")
            clearEncryptedDnsBootstrapIps()
            setEncryptedDnsDohUrl("")
            setEncryptedDnsDnscryptProviderName("")
            setEncryptedDnsDnscryptPublicKey("")
        }
    }

    fun setCustomDohResolver(
        dohUrl: String,
        bootstrapIps: List<String>,
    ) {
        val normalizedBootstrapIps = normalizeDnsBootstrapIps(bootstrapIps)
        updateDnsSetting(
            key = "encryptedDnsDohUrl",
            value = dohUrl,
        ) {
            val host =
                runCatching {
                    java.net
                        .URI(dohUrl.trim())
                        .host
                        .orEmpty()
                }.getOrDefault("")
            val port =
                runCatching {
                    val uri = java.net.URI(dohUrl.trim())
                    if (uri.port > 0) uri.port else defaultDnsPort
                }.getOrDefault(defaultDnsPort)
            setDnsMode(DnsModeEncrypted)
            setDnsProviderId(DnsProviderCustom)
            setDnsIp(normalizedBootstrapIps.firstOrNull().orEmpty())
            setEncryptedDnsProtocol(EncryptedDnsProtocolDoh)
            setEncryptedDnsHost(host)
            setEncryptedDnsPort(port)
            setEncryptedDnsTlsServerName(host)
            clearEncryptedDnsBootstrapIps()
            addAllEncryptedDnsBootstrapIps(normalizedBootstrapIps)
            setEncryptedDnsDohUrl(dohUrl.trim())
            setEncryptedDnsDnscryptProviderName("")
            setEncryptedDnsDnscryptPublicKey("")
        }
    }

    fun setCustomDotResolver(
        protocol: String,
        selectedMode: Mode,
        host: String,
        port: Int,
        tlsServerName: String,
        bootstrapIps: List<String>,
    ) {
        require(protocol == EncryptedDnsProtocolDot || protocol == EncryptedDnsProtocolDoq)
        if (protocol == EncryptedDnsProtocolDoq && !canSaveDoq(selectedMode)) return onNotice(DoqRejectedNotice)
        val normalizedBootstrapIps = normalizeDnsBootstrapIps(bootstrapIps)
        updateDnsSetting(
            key = "encryptedDnsHost",
            value = host,
            canApply = { protocol != EncryptedDnsProtocolDoq || canSaveDoq(selectedMode) },
            requiresVpnStartReservation = protocol == EncryptedDnsProtocolDoq,
            canApplyInTransaction = {
                protocol != EncryptedDnsProtocolDoq ||
                    (ripdpiMode == Mode.Proxy.preferenceValue && canSaveDoq(selectedMode))
            },
        ) {
            setDnsMode(DnsModeEncrypted)
            setDnsProviderId(DnsProviderCustom)
            setDnsIp(normalizedBootstrapIps.firstOrNull().orEmpty())
            setEncryptedDnsProtocol(protocol)
            if (!usesTlsRoots(protocol)) setEncryptedDnsTlsRootsPem("")
            setEncryptedDnsHost(host.trim())
            setEncryptedDnsPort(port)
            setEncryptedDnsTlsServerName(tlsServerName.trim())
            clearEncryptedDnsBootstrapIps()
            addAllEncryptedDnsBootstrapIps(normalizedBootstrapIps)
            setEncryptedDnsDohUrl("")
            setEncryptedDnsDnscryptProviderName("")
            setEncryptedDnsDnscryptPublicKey("")
        }
    }

    fun setCustomDnsCryptResolver(
        host: String,
        port: Int,
        providerName: String,
        publicKey: String,
        bootstrapIps: List<String>,
    ) {
        val normalizedBootstrapIps = normalizeDnsBootstrapIps(bootstrapIps)
        updateDnsSetting(
            key = "encryptedDnsDnscryptProviderName",
            value = providerName,
        ) {
            setDnsMode(DnsModeEncrypted)
            setDnsProviderId(DnsProviderCustom)
            setDnsIp(normalizedBootstrapIps.firstOrNull().orEmpty())
            setEncryptedDnsProtocol(EncryptedDnsProtocolDnsCrypt)
            setEncryptedDnsTlsRootsPem("")
            setEncryptedDnsHost(host.trim())
            setEncryptedDnsPort(port)
            setEncryptedDnsTlsServerName("")
            clearEncryptedDnsBootstrapIps()
            addAllEncryptedDnsBootstrapIps(normalizedBootstrapIps)
            setEncryptedDnsDohUrl("")
            setEncryptedDnsDnscryptProviderName(providerName.trim())
            setEncryptedDnsDnscryptPublicKey(publicKey.trim())
        }
    }

    fun setCustomOdohResolver(
        fields: OdohResolverFields,
        bootstrapIps: List<String>,
    ) {
        require(fields.isValid(clock.wallMillis() / MillisecondsPerSecond))
        val url = java.net.URI(fields.proxyUrl.trim())
        val normalizedBootstrapIps = normalizeDnsBootstrapIps(bootstrapIps)
        updateDnsSetting(
            key = "encryptedDnsOdohProxyUrl",
            value = fields.proxyUrl,
        ) {
            setDnsMode(DnsModeEncrypted)
            setDnsProviderId(DnsProviderCustom)
            setDnsIp(normalizedBootstrapIps.firstOrNull().orEmpty())
            setEncryptedDnsProtocol(EncryptedDnsProtocolOdoh)
            setEncryptedDnsHost(url.host)
            setEncryptedDnsPort(url.port.takeIf { it > 0 } ?: defaultDnsPort)
            setEncryptedDnsTlsServerName(url.host)
            clearEncryptedDnsBootstrapIps()
            addAllEncryptedDnsBootstrapIps(normalizedBootstrapIps)
            setEncryptedDnsDohUrl("")
            setEncryptedDnsDnscryptProviderName("")
            setEncryptedDnsDnscryptPublicKey("")
            setEncryptedDnsOdohProxyUrl(fields.proxyUrl.trim())
            setEncryptedDnsOdohProxyOperatorId(fields.proxyOperatorId.trim())
            setEncryptedDnsOdohTargetHost(fields.targetHost.trim())
            setEncryptedDnsOdohTargetPath(fields.targetPath.trim())
            setEncryptedDnsOdohTargetOperatorId(fields.targetOperatorId.trim())
            setEncryptedDnsOdohConfigSource(fields.configSource)
            setEncryptedDnsOdohConfigsHex(fields.configsHex.trim())
            setEncryptedDnsOdohConfigsRetrievedAtSecs(fields.configsRetrievedAtSecs)
            setEncryptedDnsOdohConfigsTtlSecs(fields.configsTtlSecs)
        }
    }

    fun setTlsRoots(pem: String) {
        updateDnsSetting(
            key = "encryptedDnsTlsRootsPem",
            value = if (pem.isBlank()) "" else "set",
        ) {
            setEncryptedDnsTlsRootsPem(pem.trim())
        }
    }

    fun sendDnsThroughRelay() {
        updateDnsSetting(
            key = "relayDnsOverTunnelEnabled",
            value = "true",
        ) {
            setRelayDnsOverTunnelEnabled(true)
        }
    }

    fun setIpv6Enabled(enabled: Boolean) {
        updateDnsSetting(
            key = "ipv6Enable",
            value = enabled.toString(),
        ) {
            setIpv6Enable(enabled)
        }
    }

    private fun updateDnsSetting(
        key: String,
        value: String,
        canApply: () -> Boolean = { true },
        canApplyInTransaction: com.poyka.ripdpi.proto.AppSettings.Builder.() -> Boolean = { true },
        requiresVpnStartReservation: Boolean = false,
        transform: SettingsMutation,
    ) {
        mutations.launch(onFailure = { onNotice(it) }) {
            // Only DoQ can be refused here: the VPN started, or is starting, after the save was requested.
            if (!canApply()) return@launch onNotice(DoqRejectedNotice)
            val lease =
                if (requiresVpnStartReservation) {
                    serviceIntentArbiter.tryReserveDoqSave(canApply)
                } else {
                    null
                }
            if (requiresVpnStartReservation && lease == null) return@launch onNotice(DoqRejectedNotice)
            val applied =
                try {
                    updateSettingAndAwait(
                        key = key,
                        value = value,
                        canApply = canApplyInTransaction,
                        transform = transform,
                    )
                } finally {
                    lease?.close()
                }
            if (!applied) return@launch onNotice(DoqRejectedNotice)
            if (canApply()) applySavedDnsToRunningService()
        }
    }

    private fun canSaveDoq(selectedMode: Mode): Boolean {
        val (status, activeMode) = serviceStateStore.status.value
        return selectedMode == Mode.Proxy && !(status != AppStatus.Halted && activeMode == Mode.VPN)
    }

    private suspend fun applySavedDnsToRunningService() {
        val (status, mode) = serviceStateStore.status.value
        if (status != AppStatus.Running) {
            return
        }
        val result =
            reconnectCoordinator.reconnect(
                com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectRequest
                    .CurrentSaved(mode),
            )
        if (result is com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectResult.Failed) {
            onReconnectFailure(result)
        } else {
            onReconnectSuccess()
        }
    }
}

private val DoqRejectedNotice =
    SettingsEffect.Notice(
        com.poyka.ripdpi.R.string.advanced_settings_unsaved_change,
        com.poyka.ripdpi.R.string.dns_custom_doq_unavailable,
        SettingsNoticeTone.Warning,
    )
