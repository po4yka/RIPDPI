package com.poyka.ripdpi.service.vpn.dns

import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.dns.DnsModeEncrypted
import com.poyka.ripdpi.data.dns.DnsModePlainUdp
import com.poyka.ripdpi.data.dns.DnsProviderCloudflare
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoh
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoq
import com.poyka.ripdpi.data.dns.TemporaryResolverOverride
import com.poyka.ripdpi.data.dns.activeDnsSettings
import com.poyka.ripdpi.data.network.CellularNetworkIdentityTuple
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.network.WifiNetworkIdentityTuple
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.ServiceStartupRejectedException
import com.poyka.ripdpi.service.platform.network.classifyNetworkHandover
import com.poyka.ripdpi.service.runtime.vpn.dns.planResolverRefresh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnResolverRuntimeTest {
    @Test
    fun `doq is accepted for proxy targets but rejected before vpn composition`() {
        val doqDns =
            AppSettingsSerializer.defaultValue
                .toBuilder()
                .setDnsMode(DnsModeEncrypted)
                .setEncryptedDnsProtocol(EncryptedDnsProtocolDoq)
                .build()
                .activeDnsSettings()

        requireSupportedVpnDnsTransport(Mode.Proxy, doqDns)
        val rejection =
            assertThrows(ServiceStartupRejectedException::class.java) {
                requireSupportedVpnDnsTransport(Mode.VPN, doqDns)
            }
        assertEquals(FailureReason.NativeError("DoQ is supported only in Proxy mode"), rejection.reason)
    }

    @Test
    fun `empty route digest preserves legacy signature while policy mutations change it`() {
        val activeDns = AppSettingsSerializer.defaultValue.activeDnsSettings()
        val legacy = dnsSignature(activeDns, overrideReason = null)

        assertEquals(legacy, dnsSignature(activeDns, overrideReason = null, destinationRoutingDigest = ""))
        assertNotEquals(legacy, dnsSignature(activeDns, overrideReason = null, destinationRoutingDigest = "route-a"))
        assertNotEquals(
            legacy,
            dnsSignature(activeDns, overrideReason = null, underlayLeaseGeneration = 17L),
        )
        assertEquals(
            dnsSignature(activeDns, overrideReason = null, underlayLeaseGeneration = 17L),
            dnsSignature(activeDns, overrideReason = null, underlayLeaseGeneration = 17L),
        )
    }

    @Test
    fun `resolver override takes precedence over persisted settings`() {
        val settings =
            AppSettingsSerializer.defaultValue
                .toBuilder()
                .setDnsMode(DnsModePlainUdp)
                .setDnsIp("9.9.9.9")
                .build()

        val override =
            TemporaryResolverOverride(
                resolverId = DnsProviderCloudflare,
                protocol = EncryptedDnsProtocolDoh,
                host = "cloudflare-dns.com",
                port = 443,
                tlsServerName = "cloudflare-dns.com",
                bootstrapIps = listOf("1.1.1.1", "1.0.0.1"),
                dohUrl = "https://cloudflare-dns.com/dns-query",
                dnscryptProviderName = "",
                dnscryptPublicKey = "",
                reason = "UDP DNS showed udp_blocked",
                appliedAt = 10L,
            )

        val resolution = resolveEffectiveDns(settings, override)

        assertEquals(DnsModeEncrypted, resolution.activeDns.mode)
        assertEquals(DnsProviderCloudflare, resolution.activeDns.providerId)
        assertEquals("1.1.1.1", resolution.activeDns.dnsIp)
        assertEquals("UDP DNS showed udp_blocked", resolution.override?.reason)
        assertFalse(resolution.shouldClearOverride)
    }

    @Test
    fun `matching persisted encrypted settings clear temporary override`() {
        val settings =
            AppSettingsSerializer.defaultValue
                .toBuilder()
                .setDnsMode(DnsModeEncrypted)
                .setDnsProviderId(DnsProviderCloudflare)
                .setDnsIp("1.1.1.1")
                .setEncryptedDnsProtocol(EncryptedDnsProtocolDoh)
                .setEncryptedDnsHost("cloudflare-dns.com")
                .setEncryptedDnsPort(443)
                .setEncryptedDnsTlsServerName("cloudflare-dns.com")
                .addAllEncryptedDnsBootstrapIps(listOf("1.1.1.1", "1.0.0.1"))
                .setEncryptedDnsDohUrl("https://cloudflare-dns.com/dns-query")
                .build()

        val override =
            TemporaryResolverOverride(
                resolverId = DnsProviderCloudflare,
                protocol = EncryptedDnsProtocolDoh,
                host = "cloudflare-dns.com",
                port = 443,
                tlsServerName = "cloudflare-dns.com",
                bootstrapIps = listOf("1.1.1.1", "1.0.0.1"),
                dohUrl = "https://cloudflare-dns.com/dns-query",
                dnscryptProviderName = "",
                dnscryptPublicKey = "",
                reason = "temporary override",
                appliedAt = 10L,
            )

        val resolution = resolveEffectiveDns(settings, override)

        assertEquals(DnsProviderCloudflare, resolution.activeDns.providerId)
        assertTrue(resolution.shouldClearOverride)
        assertNull(resolution.override)
    }

    @Test
    fun `resolver refresh requests tunnel rebuild when signature changes`() {
        val settings =
            AppSettingsSerializer.defaultValue
                .toBuilder()
                .setDnsMode(DnsModePlainUdp)
                .setDnsIp("9.9.9.9")
                .build()

        val override =
            TemporaryResolverOverride(
                resolverId = DnsProviderCloudflare,
                protocol = EncryptedDnsProtocolDoh,
                host = "cloudflare-dns.com",
                port = 443,
                tlsServerName = "cloudflare-dns.com",
                bootstrapIps = listOf("1.1.1.1", "1.0.0.1"),
                dohUrl = "https://cloudflare-dns.com/dns-query",
                dnscryptProviderName = "",
                dnscryptPublicKey = "",
                reason = "temporary override",
                appliedAt = 10L,
            )

        val initialSignature = dnsSignature(settings.activeDnsSettings(), overrideReason = null)
        val plan =
            planResolverRefresh(
                settings = settings,
                override = override,
                currentSignature = initialSignature,
                tunnelRunning = true,
            )

        assertTrue(plan.requiresTunnelRebuild)
        assertEquals(DnsProviderCloudflare, plan.resolution.activeDns.providerId)
    }

    @Test
    fun `resolver refresh does not rebuild inactive tunnel`() {
        val settings = AppSettingsSerializer.defaultValue

        val plan =
            planResolverRefresh(
                settings = settings,
                override = null,
                currentSignature = null,
                tunnelRunning = false,
            )

        assertFalse(plan.requiresTunnelRebuild)
        assertFalse(plan.resolution.shouldClearOverride)
    }

    @Test
    fun `network handover classification distinguishes transport refresh and loss`() {
        val wifi =
            NetworkFingerprint(
                transport = "wifi",
                networkValidated = true,
                captivePortalDetected = false,
                privateDnsMode = "system",
                dnsServers = listOf("1.1.1.1"),
                wifi =
                    WifiNetworkIdentityTuple(
                        ssid = "home",
                        bssid = "00:11:22:33:44:55",
                        gateway = "192.168.1.1",
                    ),
            )
        val refreshedWifi =
            NetworkFingerprint(
                transport = "wifi",
                networkValidated = true,
                captivePortalDetected = false,
                privateDnsMode = "system",
                dnsServers = listOf("8.8.8.8"),
                wifi =
                    WifiNetworkIdentityTuple(
                        ssid = "home",
                        bssid = "00:11:22:33:44:55",
                        gateway = "192.168.1.1",
                    ),
            )
        val cellular =
            NetworkFingerprint(
                transport = "cellular",
                networkValidated = true,
                captivePortalDetected = false,
                privateDnsMode = "system",
                dnsServers = listOf("1.1.1.1"),
                cellular =
                    CellularNetworkIdentityTuple(
                        operatorCode = "25001",
                        simOperatorCode = "25001",
                        carrierId = 1,
                        dataNetworkType = "lte",
                        roaming = false,
                    ),
            )

        assertEquals("link_refresh", classifyNetworkHandover(wifi, refreshedWifi))
        assertEquals("transport_switch", classifyNetworkHandover(wifi, cellular))
        assertEquals("connectivity_loss", classifyNetworkHandover(wifi, null))
        assertEquals("connectivity_restore", classifyNetworkHandover(null, cellular))
        assertNull(classifyNetworkHandover(wifi, wifi))
        assertNull(classifyNetworkHandover(null, null))
    }
}
