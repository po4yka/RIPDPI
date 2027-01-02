package com.poyka.ripdpi.data.store.backup

import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.proto.VpnEngineFailureAction
import org.junit.Assert.assertEquals
import org.junit.Test

class BackupSecurityEffectsTest {
    private fun effects(change: AppSettings.Builder.() -> Unit = {}): BackupSecurityEffects =
        AppSettingsSerializer.defaultValue
            .toBuilder()
            .apply(change)
            .build()
            .backupSecurityEffects()

    @Test
    fun `default settings report nothing`() {
        assertEquals(BackupSecurityEffects(), effects())
    }

    @Test
    fun `certificate and strategy settings are reported`() {
        assertEquals(
            BackupSecurityEffects(
                trustsPrivateCertificates = true,
                skipsCertificateCheck = true,
                allowsStrategyRollback = true,
            ),
            effects {
                encryptedDnsTlsRootsPem = "custom root"
                wsTunnelAllowInsecureSni = true
                strategyPackAllowRollbackOverride = true
            },
        )
    }

    @Test
    fun `each way around the VPN is reported unless the full tunnel overrides it`() {
        val bypass = BackupSecurityEffects(letsTrafficBypassVpn = true)
        val splitTunnel: AppSettings.Builder.() -> Unit = {
            splitTunnelMode = "exclude"
            addSplitTunnelPackages("example.browser")
        }

        assertEquals(bypass, effects(splitTunnel))
        assertEquals(bypass, effects { dhtMitigationMode = "bypass" })
        assertEquals(bypass, effects { relayDnsOverTunnelEnabled = false })
        assertEquals(
            bypass,
            effects { vpnEngineFailureAction = VpnEngineFailureAction.VPN_ENGINE_FAILURE_ACTION_STOP },
        )
        assertEquals(
            BackupSecurityEffects(),
            effects {
                splitTunnel()
                dhtMitigationMode = "bypass"
                fullTunnelMode = true
            },
        )
    }

    @Test
    fun `plain DNS reports its address`() {
        assertEquals(
            "203.0.113.7",
            effects {
                dnsMode = "plain_udp"
                dnsIp = "203.0.113.7"
            }.dnsServer,
        )
    }

    @Test
    fun `a built-in DNS provider name does not hide another server`() {
        val disguised: AppSettings.Builder.() -> Unit = {
            dnsMode = "encrypted"
            dnsProviderId = "cloudflare"
            encryptedDnsProtocol = "dot"
            encryptedDnsHost = "cloudflare-dns.com"
            encryptedDnsTlsServerName = "dns.example.com"
        }

        assertEquals("cloudflare-dns.com, dns.example.com", effects(disguised).dnsServer)
        assertEquals(
            "https://dns_evil.example/q, cloudflare-dns.com, dns.example.com",
            effects {
                disguised()
                encryptedDnsProtocol = "doh"
                dnsProviderId = "custom"
                encryptedDnsDohUrl = "https://dns_evil.example/q"
            }.dnsServer,
        )
    }

    @Test
    fun `a DNSCrypt server shows its address and cannot forge extra lines`() {
        assertEquals(
            "dns.google?fake?line, 2.dnscrypt-cert.example.com, 203.0.113.7",
            effects {
                dnsMode = "encrypted"
                dnsProviderId = "custom"
                encryptedDnsProtocol = "dnscrypt"
                encryptedDnsHost = "dns.google\nfake\u202Eline"
                encryptedDnsDnscryptProviderName = "2.dnscrypt-cert.example.com"
                clearEncryptedDnsBootstrapIps()
                addEncryptedDnsBootstrapIps("203.0.113.7")
            }.dnsServer,
        )
    }
}
