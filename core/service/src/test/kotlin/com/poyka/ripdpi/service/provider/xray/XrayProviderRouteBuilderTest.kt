package com.poyka.ripdpi.service.provider.xray

import com.poyka.ripdpi.core.LocalSocksCredentials
import com.poyka.ripdpi.data.profile.xray.DurableXrayProfileStore
import com.poyka.ripdpi.data.profile.xray.VpnProviderKind
import com.poyka.ripdpi.data.xray.XrayProfile
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Route builder: renders from the durable profile, never throws / leaks the
 * secret config on rejection, and aligns the route inbound port with the
 * profile (decision 3).
 */
class XrayProviderRouteBuilderTest {
    private val store = FakeDurableXrayProfileStore()
    private val sessionCredentials = LocalSocksCredentials("session-user", "session-pass")

    private suspend fun XrayProviderRouteBuilder.buildFor(profileId: String) =
        build(store.load(profileId), sessionCredentials)

    private val validProfile =
        XrayProfile(
            name = "Tokyo",
            outbound =
                XrayProfile.Outbound(
                    serverAddress = "edge.example.com",
                    serverPort = 8443,
                    uuid = "11111111-2222-3333-4444-555555555555",
                    flow = "xtls-rprx-vision",
                    security = XrayProfile.Security.REALITY,
                    network = XrayProfile.Network.TCP,
                    reality =
                        XrayProfile.Reality(
                            publicKey = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8",
                            serverName = "www.cloudflare.com",
                            shortId = "ab12",
                        ),
                ),
            inbound = XrayProfile.LocalInbound(port = 10810),
        )

    @Test
    fun `relay endpoint is transiently resolved while profile DNS and SNI remain intact`() =
        runTest {
            val profile =
                validProfile.copy(
                    dns = XrayProfile.DnsSettings(servers = listOf("https://dns.example/dns-query")),
                )
            store.save("default", profile)
            val requested = mutableListOf<String>()
            val builder =
                XrayProviderRouteBuilder(resolveEndpoint = {
                    requested += it
                    listOf("192.0.2.${requested.size}")
                })
            val first = builder.buildFor("default") as XrayProviderRouteBuilder.Result.Resolved
            val second = builder.buildFor("default") as XrayProviderRouteBuilder.Result.Resolved
            assertTrue(first.renderedConfig.contains("192.0.2.1"))
            assertTrue(second.renderedConfig.contains("192.0.2.2"))
            assertTrue(first.renderedConfig.contains("www.cloudflare.com"))
            assertTrue(first.renderedConfig.contains("https://dns.example/dns-query"))
            // Loopback is shared by every installed app: the inbound requires this session's credentials.
            assertTrue(
                first.renderedConfig.contains(
                    "\"auth\":\"password\",\"accounts\":" +
                        "[{\"user\":\"session-user\",\"pass\":\"session-pass\"}]",
                ),
            )
            assertFalse(first.renderedConfig.contains("noauth"))
            assertEquals(listOf("edge.example.com", "edge.example.com"), requested)
            assertEquals(profile, store.load("default"))
        }

    @Test
    fun `VPN bootstrap supplies every resolved IP to the Xray TCP race`() =
        runTest {
            val addresses = listOf("192.0.2.44", "2001:db8::10", "192.0.2.11")
            val builder = XrayProviderRouteBuilder(resolveEndpoint = { addresses })
            val host = validProfile.outbound.serverAddress + "."
            val profile =
                validProfile.copy(
                    outbound = validProfile.outbound.copy(serverAddress = host),
                    dns = validProfile.dns.copy(queryStrategy = "UseIPv4"),
                )
            val result = builder.build(profile, sessionCredentials) as XrayProviderRouteBuilder.Result.Resolved
            val config =
                kotlinx.serialization.json.Json
                    .parseToJsonElement(result.renderedConfig)
                    .jsonObject
            val dns = config.getValue("dns").jsonObject
            assertEquals("UseIP", dns.getValue("queryStrategy").jsonPrimitive.content)
            dns.getValue("servers").jsonArray.forEach {
                assertEquals(
                    "UseIPv4",
                    it.jsonObject
                        .getValue("queryStrategy")
                        .jsonPrimitive.content,
                )
            }
            assertEquals(
                addresses,
                config
                    .getValue("dns")
                    .jsonObject
                    .getValue("hosts")
                    .jsonObject
                    .getValue("full:${host.removeSuffix(".")}")
                    .jsonArray
                    .map { it.jsonPrimitive.content },
            )
            val proxy =
                config
                    .getValue("outbounds")
                    .jsonArray
                    .first()
                    .jsonObject
            val server =
                proxy
                    .getValue("settings")
                    .jsonObject
                    .getValue("vnext")
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals(host, server.getValue("address").jsonPrimitive.content)
            val sockopt =
                proxy
                    .getValue("streamSettings")
                    .jsonObject
                    .getValue("sockopt")
                    .jsonObject
            assertEquals("ForceIP", sockopt.getValue("domainStrategy").jsonPrimitive.content)
            assertTrue(
                sockopt
                    .getValue("happyEyeballs")
                    .jsonObject
                    .getValue("tryDelayMs")
                    .jsonPrimitive.int > 0,
            )
        }

    @Test
    fun `numeric endpoint needs no DNS and empty bootstrap is rejected`() =
        runTest {
            val builder = XrayProviderRouteBuilder(resolveEndpoint = { emptyList() })
            store.save("numeric", validProfile.copy(outbound = validProfile.outbound.copy(serverAddress = "192.0.2.1")))
            assertTrue(builder.buildFor("numeric") is XrayProviderRouteBuilder.Result.Resolved)
            store.save("hostname", validProfile)
            assertTrue(runCatching { builder.buildFor("hostname") }.isFailure)
        }

    @Test
    fun `implicit TLS server name survives numeric endpoint replacement`() =
        runTest {
            val profile =
                validProfile.copy(
                    outbound =
                        validProfile.outbound.copy(
                            security = XrayProfile.Security.TLS,
                            reality = null,
                            tls = XrayProfile.Tls(serverName = ""),
                        ),
                )
            store.save("tls", profile)
            val builder = XrayProviderRouteBuilder(resolveEndpoint = { listOf("192.0.2.1") })
            val resolved = builder.buildFor("tls") as XrayProviderRouteBuilder.Result.Resolved
            assertTrue(resolved.renderedConfig.contains("\"serverName\":\"edge.example.com\""))
            assertTrue(resolved.renderedConfig.contains("192.0.2.1"))
        }

    @Test
    fun `implicit server identity uses active security even with absent TLS settings`() =
        runTest {
            val reality = checkNotNull(validProfile.outbound.reality)
            val outbounds =
                listOf(
                    validProfile.outbound.copy(reality = reality.copy(serverName = "")),
                    validProfile.outbound.copy(security = XrayProfile.Security.TLS, tls = null),
                    validProfile.outbound.copy(
                        security = XrayProfile.Security.REALITY,
                        network = XrayProfile.Network.XHTTP,
                        flow = "",
                        reality = reality.copy(serverName = ""),
                        xhttp = XrayProfile.Xhttp(),
                    ),
                )
            val builder = XrayProviderRouteBuilder(resolveEndpoint = { listOf("192.0.2.1") })
            for (outbound in outbounds) {
                val profile = validProfile.copy(outbound = outbound)
                store.save("implicit", profile)
                val resolved = builder.buildFor("implicit") as XrayProviderRouteBuilder.Result.Resolved
                assertTrue(resolved.renderedConfig.contains("\"serverName\":\"edge.example.com\""))
                if (outbound.network == XrayProfile.Network.XHTTP) {
                    assertTrue(resolved.renderedConfig.contains("\"host\":\"edge.example.com\""))
                }
                assertEquals(profile, store.load("implicit"))
            }
        }

    @Test
    fun `REALITY XHTTP validates against embedded upstream release tag`() =
        runTest {
            val xhttpProfile =
                validProfile.copy(
                    outbound =
                        validProfile.outbound.copy(
                            network = XrayProfile.Network.XHTTP,
                            flow = "",
                            xhttp = XrayProfile.Xhttp(),
                        ),
                )
            store.save("xhttp", xhttpProfile)

            val result =
                XrayProviderRouteBuilder(resolveEndpoint = { listOf("192.0.2.1") })
                    .buildFor("xhttp")

            assertTrue(result is XrayProviderRouteBuilder.Result.Resolved)
        }

    @Test
    fun `NoProfile when no durable profile persisted`() =
        runTest {
            val result =
                XrayProviderRouteBuilder(
                    resolveEndpoint = { listOf("192.0.2.1") },
                ).buildFor("missing")
            assertEquals(XrayProviderRouteBuilder.Result.NoProfile, result)
        }

    @Test
    fun `Resolved aligns the route inbound port with the profile`() =
        runTest {
            store.save("default", validProfile)
            val result =
                XrayProviderRouteBuilder(
                    resolveEndpoint = { listOf("192.0.2.1") },
                ).buildFor("default")
            assertTrue(result is XrayProviderRouteBuilder.Result.Resolved)
            val resolved = result as XrayProviderRouteBuilder.Result.Resolved
            assertEquals(VpnProviderKind.Xray, resolved.route.kind)
            assertEquals(10810, resolved.route.xrayConfig.localInboundPort)
        }

    @Test
    fun `Rejected carries findings but never the secret config`() =
        runTest {
            // VLESS flow empty -> validator rejects with VLESS_FLOW_MISSING.
            val invalid =
                validProfile.copy(outbound = validProfile.outbound.copy(flow = ""))
            store.save("bad", invalid)
            val result = XrayProviderRouteBuilder(resolveEndpoint = { listOf("192.0.2.1") }).buildFor("bad")
            assertTrue(result is XrayProviderRouteBuilder.Result.Rejected)
            val rejected = result as XrayProviderRouteBuilder.Result.Rejected
            assertTrue(rejected.findings.isNotEmpty())
            // The rejection must never carry the UUID / key (only typed findings).
            val asText = rejected.findings.joinToString { "${it.code} ${it.path} ${it.message}" }
            assertFalse(asText.contains("11111111-2222-3333"))
            assertFalse(asText.contains("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"))
        }
}

internal class FakeDurableXrayProfileStore : DurableXrayProfileStore {
    private val profiles = mutableMapOf<String, XrayProfile>()
    var onLoad: suspend () -> Unit = {}

    override suspend fun load(profileId: String): XrayProfile? {
        onLoad()
        return profiles[profileId]
    }

    override suspend fun save(
        profileId: String,
        profile: XrayProfile,
    ) {
        profiles[profileId] = profile
    }

    override suspend fun clear(profileId: String) {
        profiles.remove(profileId)
    }

    override suspend fun listProfileIds(): List<String> = profiles.keys.sorted()
}
