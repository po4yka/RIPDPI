package com.poyka.ripdpi.ui.screens.settings.dns

import com.poyka.ripdpi.data.dns.DnsModeEncrypted
import com.poyka.ripdpi.data.dns.DnsProviderCloudflare
import com.poyka.ripdpi.data.dns.DnsProviderCustom
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDnsCrypt
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoh
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoq
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDot
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolOdoh
import com.poyka.ripdpi.ui.feature.settings.dns.DnsUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsTlsRootsSectionTest {
    @Test
    fun `only complete certificates pass`() {
        assertTrue(isCertificatePem(TestCaPem))
        assertTrue(isCertificatePem("$TestCaPem\n$TestCaPem\n"))
        assertFalse(isCertificatePem("not a certificate"))
        assertFalse(isCertificatePem(TestCaPem.replace("MIIB", "AAAA")))
        assertFalse(isCertificatePem(TestCaPem.removeSuffix("-----END CERTIFICATE-----")))
        assertFalse(isCertificatePem(TestCaPem + "\n-----BEGIN OTHER-----\nAAAA\n-----END OTHER-----"))
    }

    @Test
    fun `the field shows only where the resolver reads it or while a value is saved`() {
        val custom = DnsUiState(dnsMode = DnsModeEncrypted, dnsProviderId = DnsProviderCustom)
        val shown =
            listOf(
                EncryptedDnsProtocolDoh,
                EncryptedDnsProtocolDot,
                EncryptedDnsProtocolOdoh,
                EncryptedDnsProtocolDoq,
                EncryptedDnsProtocolDnsCrypt,
            ).filter { custom.copy(encryptedDnsProtocol = it).showsTlsRoots(isVpn = true) }
        assertEquals(listOf(EncryptedDnsProtocolDoh, EncryptedDnsProtocolDot, EncryptedDnsProtocolOdoh), shown)

        val doh = custom.copy(encryptedDnsProtocol = EncryptedDnsProtocolDoh)
        assertFalse(doh.showsTlsRoots(isVpn = false))
        assertFalse(doh.copy(dnsProviderId = DnsProviderCloudflare).showsTlsRoots(isVpn = true))
        assertTrue(DnsUiState(tlsRootsPem = TestCaPem).showsTlsRoots(isVpn = false))
    }
}

internal const val TestCaPem = """-----BEGIN CERTIFICATE-----
MIIBXTCCAQSgAwIBAgIUD+x+hnfZqxBJ+GoiT3hwPmsR800wCgYIKoZIzj0EAwIw
FDESMBAGA1UEAwwJVGVzdCBSb290MCAXDTI2MTIyMjExMjUwN1oYDzIxMjYxMTI4
MTEyNTA3WjAUMRIwEAYDVQQDDAlUZXN0IFJvb3QwWTATBgcqhkjOPQIBBggqhkjO
PQMBBwNCAASGDfmvygdO7BM9j/DgMUAkZ0ONWmJqGa9eTi2z7NMcZ0DbR/K29QaZ
YkK9fXWerrjEnOPIJ8AoQ3+86b3aVWETozIwMDAdBgNVHQ4EFgQUO1WUgsLICimz
c2nL1wCvuwCiZlgwDwYDVR0TAQH/BAUwAwEB/zAKBggqhkjOPQQDAgNHADBEAiAo
96H/Z1I6p4Zb09/oHPSObgx7UlbWs0eDr6AFsaGy/wIgOh4ScprK8YVuPqla7UXY
Sk1OK+/vwDmPCBQmERPQPAU=
-----END CERTIFICATE-----"""
