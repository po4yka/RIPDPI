package com.poyka.ripdpi.data

import com.poyka.ripdpi.data.relay.RelayTrustDomain
import com.poyka.ripdpi.data.relay.detectRelayChainTrustWarning
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

private const val SampleCloudflareValue = "sample-cloudflare-value"

class RelayStoresTest {
    @Test
    fun `relay chain trust warning reports missing hop metadata`() {
        val warning =
            detectRelayChainTrustWarning(
                entry = RelayTrustDomain(jurisdiction = "", operatorName = "Entry Transit"),
                exit = RelayTrustDomain(jurisdiction = "NL", operatorName = "Exit Transit"),
            )

        assertEquals(true, warning?.missingEntryTrustDomain)
        assertEquals(false, warning?.missingExitTrustDomain)
        assertEquals(null, warning?.sharedJurisdiction)
        assertEquals(null, warning?.sharedOperatorName)
    }

    @Test
    fun `relay credential record preserves masque auth variants`() {
        val json = Json { ignoreUnknownKeys = true }
        val record =
            RelayCredentialRecord(
                profileId = "masque",
                masqueAuthMode = RelayMasqueAuthModeCloudflareMtls,
                masqueClientCertificateChainPem = "-----BEGIN CERTIFICATE-----\nfixture\n-----END CERTIFICATE-----",
                masqueClientPrivateKeyPem = "-----BEGIN PRIVATE KEY-----\nfixture\n-----END PRIVATE KEY-----",
            )

        val encoded = json.encodeToString(RelayCredentialRecord.serializer(), record)
        val decoded = json.decodeFromString(RelayCredentialRecord.serializer(), encoded)

        assertEquals(record, decoded)
    }

    @Test
    fun `relay profile record preserves independent masque protocol policies`() {
        val json = Json { ignoreUnknownKeys = true }
        val record =
            RelayProfileRecord(
                id = "masque-h3-tcp",
                kind = RelayKindMasque,
                masqueUrl = "https://masque.example/",
                masqueTcpProtocol = "http3",
                masqueUseHttp2Fallback = false,
            )

        val encoded = json.encodeToString(RelayProfileRecord.serializer(), record)
        val decoded = json.decodeFromString(RelayProfileRecord.serializer(), encoded)

        assertEquals(record, decoded)
    }

    @Test
    fun `relay credential record preserves tuic shadowtls and naive credentials`() {
        val json = Json { ignoreUnknownKeys = true }
        val record =
            RelayCredentialRecord(
                profileId = "multi",
                tuicUuid = "00000000-0000-0000-0000-000000000000",
                tuicPassword = "tuic-fixture",
                shadowTlsPassword = "shadow-fixture",
                naiveUsername = "naive-user",
                naivePassword = "naive-fixture",
            )

        val encoded = json.encodeToString(RelayCredentialRecord.serializer(), record)
        val decoded = json.decodeFromString(RelayCredentialRecord.serializer(), encoded)

        assertEquals(record, decoded)
    }

    @Test
    fun `relay credential record preserves cloudflare tunnel material`() {
        val json = Json { ignoreUnknownKeys = true }
        val record =
            RelayCredentialRecord(
                profileId = "cf-publish",
                vlessUuid = "00000000-0000-0000-0000-000000000000",
                cloudflareTunnelToken = SampleCloudflareValue,
                cloudflareTunnelCredentialsJson = """{"AccountTag":"fixture","TunnelSecret":"secret"}""",
            )

        val encoded = json.encodeToString(RelayCredentialRecord.serializer(), record)
        val decoded = json.decodeFromString(RelayCredentialRecord.serializer(), encoded)

        assertEquals(record, decoded)
    }

    @Test
    fun `relay credential record preserves google apps script auth key`() {
        val json = Json { ignoreUnknownKeys = true }
        val record =
            RelayCredentialRecord(
                profileId = "gas",
                appsScriptAuthKey = "apps-script-auth-fixture",
            )

        val encoded = json.encodeToString(RelayCredentialRecord.serializer(), record)
        val decoded = json.decodeFromString(RelayCredentialRecord.serializer(), encoded)

        assertEquals(record, decoded)
    }

    @Test
    fun `relay profile record preserves xHTTP and Cloudflare tunnel fields`() {
        val json = Json { ignoreUnknownKeys = true }
        val record =
            RelayProfileRecord(
                id = "cf-tunnel",
                kind = RelayKindCloudflareTunnel,
                presetId = "ru-mobile-relay",
                outboundBindIp = "192.0.2.15",
                server = "edge.example.com",
                serverName = "edge.example.com",
                vlessTransport = RelayVlessTransportXhttp,
                xhttpPath = "/xhttp",
                xhttpHost = "origin.example.com",
                cloudflareTunnelMode = RelayCloudflareTunnelModePublishLocalOrigin,
                cloudflarePublishLocalOriginUrl = "http://127.0.0.1:8080",
                cloudflareCredentialsRef = "cf-credentials",
                udpEnabled = false,
            )

        val encoded = json.encodeToString(RelayProfileRecord.serializer(), record)
        val decoded = json.decodeFromString(RelayProfileRecord.serializer(), encoded)

        assertEquals(record, decoded)
    }

    @Test
    fun `relay profile record preserves chain profile refs and p2 relay fields`() {
        val json = Json { ignoreUnknownKeys = true }
        val record =
            RelayProfileRecord(
                id = "p2",
                kind = RelayKindTuicV5,
                chainEntryProfileId = "entry",
                chainExitProfileId = "exit",
                jurisdiction = "RU",
                operatorName = "Entry Transit",
                masqueCloudflareGeohashEnabled = true,
                tuicZeroRtt = true,
                tuicCongestionControl = RelayCongestionControlCubic,
                shadowTlsInnerProfileId = "inner",
                naivePath = "/proxy",
            )

        val encoded = json.encodeToString(RelayProfileRecord.serializer(), record)
        val decoded = json.decodeFromString(RelayProfileRecord.serializer(), encoded)

        assertEquals(record, decoded)
    }

    @Test
    fun `relay profile record preserves google apps script fields`() {
        val json = Json { ignoreUnknownKeys = true }
        val record =
            RelayProfileRecord(
                id = "gas",
                kind = RelayKindGoogleAppsScript,
                appsScriptScriptIds = listOf("script-a", "script-b"),
                appsScriptGoogleIp = "142.250.185.142",
                appsScriptFrontDomain = "script.google.com",
                appsScriptSniHosts = listOf("script.google.com", "www.google.com"),
                appsScriptVerifySsl = false,
                appsScriptParallelRelay = true,
                appsScriptDirectHosts = listOf("youtube.com", "ytimg.com"),
            )

        val encoded = json.encodeToString(RelayProfileRecord.serializer(), record)
        val decoded = json.decodeFromString(RelayProfileRecord.serializer(), encoded)

        assertEquals(record, decoded)
    }

    @Test
    fun `relay profile record preserves finalmask fields`() {
        val json = Json { ignoreUnknownKeys = true }
        val record =
            RelayProfileRecord(
                id = "finalmask",
                kind = RelayKindMasque,
                finalmaskType = RelayFinalmaskTypeFragment,
                finalmaskHeaderHex = "abcd",
                finalmaskTrailerHex = "ef01",
                finalmaskRandRange = "32-96",
                finalmaskSudokuSeed = "fixture-seed",
                finalmaskFragmentPackets = 3,
                finalmaskFragmentMinBytes = 32,
                finalmaskFragmentMaxBytes = 96,
            )

        val encoded = json.encodeToString(RelayProfileRecord.serializer(), record)
        val decoded = json.decodeFromString(RelayProfileRecord.serializer(), encoded)

        assertEquals(record, decoded)
    }
}
