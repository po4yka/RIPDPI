package com.poyka.ripdpi.diagnostics.application.planning

import com.poyka.ripdpi.data.dns.ActiveDnsSettings
import com.poyka.ripdpi.data.dns.DnsModePlainUdp
import com.poyka.ripdpi.data.dns.DnsProviderCloudflare
import com.poyka.ripdpi.data.dns.DnsProviderCloudflareIp
import com.poyka.ripdpi.data.dns.DnsProviderCustom
import com.poyka.ripdpi.data.dns.EncryptedDnsPathCandidate
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoh
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDot
import com.poyka.ripdpi.data.dns.activeDnsSettings
import com.poyka.ripdpi.data.dns.builtInEncryptedDnsPathCandidates
import com.poyka.ripdpi.data.dns.isAutomaticEncryptedDnsProvider
import com.poyka.ripdpi.data.network.NativeNetworkSnapshot
import com.poyka.ripdpi.diagnostics.model.DnsTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectivityDnsTargetPlannerTest {
    private fun plainUdpDns(): ActiveDnsSettings =
        activeDnsSettings(
            dnsMode = DnsModePlainUdp,
            dnsProviderId = DnsProviderCustom,
            dnsIp = "",
        )

    @Test
    fun `explicit encrypted targets pass through unchanged`() {
        val target =
            DnsTarget(
                domain = "example.com",
                encryptedResolverId = DnsProviderCloudflare,
                encryptedProtocol = EncryptedDnsProtocolDoh,
                encryptedHost = "cloudflare-dns.com",
            )
        val result =
            ConnectivityDnsTargetPlanner.expandTargets(
                targets = listOf(target),
                activeDns = plainUdpDns(),
                preferredPath = null,
            )
        assertEquals(1, result.size)
        assertEquals(target, result.first())
    }

    @Test
    fun `target with only encryptedBootstrapIps passes through unchanged`() {
        val target =
            DnsTarget(
                domain = "example.com",
                encryptedBootstrapIps = listOf("1.1.1.1"),
            )
        val result =
            ConnectivityDnsTargetPlanner.expandTargets(
                targets = listOf(target),
                activeDns = plainUdpDns(),
                preferredPath = null,
            )
        assertEquals(1, result.size)
        assertEquals(target, result.first())
    }

    @Test
    fun `target with explicit encrypted doh url passes through unchanged`() {
        val target =
            DnsTarget(
                domain = "example.com",
                encryptedProtocol = EncryptedDnsProtocolDoh,
                encryptedDohUrl = "http://127.0.0.1:46054/dns-query",
            )
        val result =
            ConnectivityDnsTargetPlanner.expandTargets(
                targets = listOf(target),
                activeDns = plainUdpDns(),
                preferredPath = null,
            )
        assertEquals(1, result.size)
        assertEquals(target, result.first())
    }

    @Test
    fun `target with explicit encrypted host passes through unchanged`() {
        val target =
            DnsTarget(
                domain = "example.com",
                encryptedHost = "resolver.example.test",
            )
        val result =
            ConnectivityDnsTargetPlanner.expandTargets(
                targets = listOf(target),
                activeDns = plainUdpDns(),
                preferredPath = null,
            )
        assertEquals(1, result.size)
        assertEquals(target, result.first())
    }

    @Test
    fun `generic target expands to diversified candidates`() {
        val target = DnsTarget(domain = "example.com")
        val result =
            ConnectivityDnsTargetPlanner.expandTargets(
                targets = listOf(target),
                activeDns = plainUdpDns(),
                preferredPath = null,
            )
        assertAutomaticResolverMatrix(result)
        assertTrue(result.all { it.domain == "example.com" })
        assertTrue(result.all { !it.encryptedResolverId.isNullOrBlank() })
        assertTrue(result.any { it.encryptedProtocol == EncryptedDnsProtocolDoh })
        assertTrue(result.any { it.encryptedProtocol == EncryptedDnsProtocolDot })
    }

    @Test
    fun `mixed explicit and generic targets preserve ordering`() {
        val explicit =
            DnsTarget(
                domain = "explicit.com",
                encryptedResolverId = DnsProviderCloudflare,
            )
        val generic = DnsTarget(domain = "generic.com")
        val result =
            ConnectivityDnsTargetPlanner.expandTargets(
                targets = listOf(explicit, generic),
                activeDns = plainUdpDns(),
                preferredPath = null,
            )
        assertEquals("explicit.com", result.first().domain)
        assertEquals(DnsProviderCloudflare, result.first().encryptedResolverId)
        assertTrue(result.size > 2)
        assertTrue(result.drop(1).all { it.domain == "generic.com" })
    }

    @Test
    fun `preferred path leads expanded targets`() {
        val preferred =
            EncryptedDnsPathCandidate(
                resolverId = "google",
                resolverLabel = "Google",
                protocol = EncryptedDnsProtocolDot,
                host = "dns.google",
                port = 853,
                tlsServerName = "dns.google",
                bootstrapIps = listOf("8.8.8.8"),
            )
        val target = DnsTarget(domain = "example.com")
        val result =
            ConnectivityDnsTargetPlanner.expandTargets(
                targets = listOf(target),
                activeDns = plainUdpDns(),
                preferredPath = preferred,
            )
        assertNotNull(result.firstOrNull())
        assertEquals(EncryptedDnsProtocolDot, result.first().encryptedProtocol)
        assertEquals("google", result.first().encryptedResolverId)
    }

    @Test
    fun `snapshot dns server becomes udp baseline when target has no explicit udp server`() {
        val target = DnsTarget(domain = "example.com")
        val result =
            ConnectivityDnsTargetPlanner.expandTargets(
                targets = listOf(target),
                activeDns = plainUdpDns(),
                preferredPath = null,
                networkSnapshot =
                    NativeNetworkSnapshot(
                        dnsServers = listOf("", "1.1.1.1", "8.8.8.8"),
                    ),
            )

        assertTrue(result.isNotEmpty())
        assertTrue(result.all { it.udpServer == "1.1.1.1:53" })
    }

    @Test
    fun `default diagnostics limits resolver matrix`() {
        val target = DnsTarget(domain = "example.com")
        val result =
            ConnectivityDnsTargetPlanner.expandTargets(
                targets = listOf(target),
                activeDns = plainUdpDns(),
                preferredPath = null,
                resolverCandidateLimit = defaultDiagnosticsResolverCandidateLimit("default"),
            )

        assertEquals(3, result.size)
    }

    @Test
    fun `resolver audit keeps full automatic resolver matrix`() {
        val target = DnsTarget(domain = "example.com")
        val result =
            ConnectivityDnsTargetPlanner.expandTargets(
                targets = listOf(target),
                activeDns = plainUdpDns(),
                preferredPath = null,
                resolverCandidateLimit = defaultDiagnosticsResolverCandidateLimit("resolver-audit"),
            )

        assertAutomaticResolverMatrix(result)
    }

    private fun assertAutomaticResolverMatrix(targets: List<DnsTarget>) {
        val expected =
            builtInEncryptedDnsPathCandidates()
                .filter { isAutomaticEncryptedDnsProvider(it.resolverId) }
        assertEquals(expected.size, targets.size)
        assertEquals(
            expected.map { it.resolverId to it.protocol }.toSet(),
            targets.map { it.encryptedResolverId to it.encryptedProtocol }.toSet(),
        )
        val explicitOnlyProviders = setOf(DnsProviderCloudflare, DnsProviderCloudflareIp, "cloudflare-malware")
        assertTrue(targets.none { it.encryptedResolverId in explicitOnlyProviders })
    }

    @Test
    fun `explicit udp server wins over snapshot dns server`() {
        val target = DnsTarget(domain = "example.com", udpServer = "9.9.9.9")
        val result =
            ConnectivityDnsTargetPlanner.expandTargets(
                targets = listOf(target),
                activeDns = plainUdpDns(),
                preferredPath = null,
                networkSnapshot =
                    NativeNetworkSnapshot(
                        dnsServers = listOf("1.1.1.1", "8.8.8.8"),
                    ),
            )

        assertTrue(result.isNotEmpty())
        assertTrue(result.all { it.udpServer == "9.9.9.9" })
    }
}
