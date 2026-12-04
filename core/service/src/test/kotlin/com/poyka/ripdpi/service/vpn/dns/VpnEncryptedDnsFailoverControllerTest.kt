package com.poyka.ripdpi.service.vpn.dns

import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.dns.DnsProviderAdGuard
import com.poyka.ripdpi.data.dns.DnsProviderCloudflare
import com.poyka.ripdpi.data.dns.DnsProviderCloudflareIp
import com.poyka.ripdpi.data.dns.EncryptedDnsConfigInput
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoh
import com.poyka.ripdpi.data.dns.activeDnsSettings
import com.poyka.ripdpi.data.dns.buildEncryptedDnsCandidatePlan
import com.poyka.ripdpi.data.dns.builtInEncryptedDnsPathCandidates
import com.poyka.ripdpi.data.dns.toEncryptedDnsPathCandidate
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.service.policy.applied.RuntimeTunnelReadyEvidence
import com.poyka.ripdpi.service.testsupport.TestNetworkDnsBlockedPathStore
import com.poyka.ripdpi.service.testsupport.TestNetworkDnsPathPreferenceStore
import com.poyka.ripdpi.service.testsupport.TestNetworkFingerprintProvider
import com.poyka.ripdpi.service.testsupport.TestResolverOverrideStore
import com.poyka.ripdpi.service.testsupport.TestServiceClock
import com.poyka.ripdpi.service.testsupport.sampleFingerprint
import com.poyka.ripdpi.service.testsupport.sampleResolution
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnEncryptedDnsFailoverControllerTest {
    @Test
    fun `exhausted independent resolvers never activate remembered Cloudflare`() =
        runTest {
            val env = newEnv()
            val currentDns = activeDnsSettings(dnsMode = "encrypted", dnsProviderId = DnsProviderAdGuard, dnsIp = "")
            val rememberedCloudflare = requireNotNull(cloudflareDohDns().toEncryptedDnsPathCandidate())
            env.preferredPaths.rememberPreferredPath(env.fingerprint, rememberedCloudflare)
            val signature = dnsSignature(currentDns, overrideReason = null)

            env.controller.evaluate(
                state = env.state,
                activeDns = currentDns,
                currentDnsSignature = signature,
                networkScopeKey = env.fingerprint.scopeKey(),
                telemetry = dnsTelemetry(queries = 0, failures = 0),
            )
            // Enumerate the catalog independently of the planner under test.
            builtInEncryptedDnsPathCandidates()
                .filterNot { it.resolverId in setOf(DnsProviderCloudflare, DnsProviderCloudflareIp) }
                .forEach { env.state.attemptedPathKeys += it.pathKey() }

            val failoverTriggered =
                env.controller.evaluate(
                    state = env.state,
                    activeDns = currentDns,
                    currentDnsSignature = signature,
                    networkScopeKey = env.fingerprint.scopeKey(),
                    telemetry = dnsTelemetry(queries = 1, failures = 1, lastDnsError = "Connection refused"),
                )

            assertFalse(failoverTriggered)
            assertTrue(env.state.exhausted)
            assertNull(env.overrides.override.value)
        }

    @Test
    fun `exhausted failover tries the candidates again after the retry window`() =
        runTest {
            val env = newEnv()
            val currentDns = activeDnsSettings(dnsMode = "encrypted", dnsProviderId = DnsProviderAdGuard, dnsIp = "")
            val signature = dnsSignature(currentDns, overrideReason = null)

            suspend fun observe(
                queries: Long,
                failures: Long,
                error: String?,
            ) = env.controller.evaluate(
                env.state,
                currentDns,
                signature,
                env.fingerprint.scopeKey(),
                dnsTelemetry(queries, failures, error),
            )
            observe(0, 0, null)
            builtInEncryptedDnsPathCandidates().forEach { env.state.attemptedPathKeys += it.pathKey() }
            assertFalse(observe(1, 1, "Connection refused"))
            assertTrue(env.state.exhausted)

            env.clock.advanceBy(29_999L)
            assertFalse(observe(1, 1, "Connection refused"))
            env.clock.advanceBy(1L)
            assertTrue(observe(1, 1, "Connection refused"))
            assertFalse(env.state.exhausted)
        }

    @Test
    fun `failures without any network do not change the resolver`() =
        runTest {
            val env = newEnv()
            val dns = cloudflareDohDns()
            val scope = env.fingerprint.scopeKey()
            env.controller.evaluate(env.state, dns, dnsSignature(dns, null), scope, dnsTelemetry(0, 0, null))
            env.fingerprintProvider.fingerprint = null

            repeat(3) {
                val telemetry = dnsTelemetry((it + 1) * 10L, (it + 1).toLong(), "Connection refused")
                assertFalse(env.controller.evaluate(env.state, dns, dnsSignature(dns, null), scope, telemetry))
            }

            assertNull(env.overrides.override.value)
            assertEquals(0, env.state.consecutiveFailureEvents)
        }

    @Test
    fun `losing or replacing the network while choosing a fallback keeps the configured resolver`() =
        runTest {
            val cellular = sampleFingerprint().copy(transport = "cellular")
            for (replacement in listOf(null, cellular)) {
                val env = newEnv()
                var switchOnCapture = false
                val network =
                    object : NetworkFingerprintProvider {
                        override fun capture(): NetworkFingerprint? =
                            env.fingerprintProvider.capture().also {
                                if (switchOnCapture) env.fingerprintProvider.fingerprint = replacement
                            }
                    }
                val controller =
                    VpnEncryptedDnsFailoverController(env.overrides, env.preferredPaths, env.blockedPaths, network)
                val dns = cloudflareDohDns()
                val signature = dnsSignature(dns, null)
                val scope = env.fingerprint.scopeKey()
                controller.evaluate(env.state, dns, signature, scope, dnsTelemetry(0, 0))
                switchOnCapture = true

                val changed =
                    controller.evaluate(
                        env.state,
                        dns,
                        signature,
                        scope,
                        dnsTelemetry(2, 2, "resolver timeout"),
                    )
                assertFalse(changed)
                assertNull(env.overrides.override.value)
                assertTrue(env.blockedPaths.getBlockedPathKeys(scope).isEmpty())
            }
        }

    @Test
    fun `multiple failed queries in one poll trigger failover`() =
        runTest {
            val env = newEnv()
            val dns = cloudflareDohDns()
            val signature = dnsSignature(dns, null)
            val scope = env.fingerprint.scopeKey()
            assertFalse(env.controller.evaluate(env.state, dns, signature, scope, dnsTelemetry(0, 0)))

            assertTrue(
                env.controller.evaluate(env.state, dns, signature, scope, dnsTelemetry(2, 2, "resolver timeout")),
            )
            assertNotNull(env.overrides.override.value)
        }

    @Test
    fun `local failures in a burst do not reach the resolver threshold`() =
        runTest {
            val env = newEnv()
            val dns = cloudflareDohDns()
            val signature = dnsSignature(dns, null)
            val scope = env.fingerprint.scopeKey()
            env.controller.evaluate(env.state, dns, signature, scope, dnsTelemetry(0, 0))
            val mixed = dnsTelemetry(3, 3, "resolver timeout", resolverFailures = 1)
            assertFalse(env.controller.evaluate(env.state, dns, signature, scope, mixed))
            assertNull(env.overrides.override.value)
        }

    @Test
    fun `successes in a mixed poll reset the DNS failure streak`() =
        runTest {
            val env = newEnv()
            val dns = cloudflareDohDns()
            val signature = dnsSignature(dns, null)
            val scope = env.fingerprint.scopeKey()

            suspend fun observe(
                queries: Long,
                failures: Long,
            ) = env.controller.evaluate(
                env.state,
                dns,
                signature,
                scope,
                dnsTelemetry(queries, failures, "resolver timeout"),
            )
            assertFalse(observe(0, 0))
            assertFalse(observe(1, 1))
            assertFalse(observe(6, 4))
            assertNull(env.overrides.override.value)
            assertTrue(observe(7, 5))
        }

    @Test
    fun `first poll of a new bridge counts its failures`() =
        runTest {
            val env = newEnv()
            val dns = cloudflareDohDns()
            assertTrue(
                env.controller.evaluate(
                    env.state,
                    dns,
                    dnsSignature(dns, null),
                    env.fingerprint.scopeKey(),
                    dnsTelemetry(2, 2, "resolver timeout"),
                    source = DnsTelemetrySource(generation = 1),
                ),
            )
        }

    @Test
    fun `single dns failure event does not trigger failover`() =
        runTest {
            val env = newEnv()

            env.controller.evaluate(
                state = env.state,
                activeDns = cloudflareDohDns(),
                currentDnsSignature = dnsSignature(cloudflareDohDns(), overrideReason = null),
                networkScopeKey = env.fingerprint.scopeKey(),
                telemetry = dnsTelemetry(queries = 0, failures = 0),
            )

            val failoverTriggered =
                env.controller.evaluate(
                    state = env.state,
                    activeDns = cloudflareDohDns(),
                    currentDnsSignature = dnsSignature(cloudflareDohDns(), overrideReason = null),
                    networkScopeKey = env.fingerprint.scopeKey(),
                    telemetry = dnsTelemetry(queries = 1, failures = 1, lastDnsError = "resolver timeout"),
                )

            assertFalse(failoverTriggered)
            assertNull(env.overrides.override.value)
        }

    @Test
    fun `second consecutive dns failure event triggers failover to next candidate`() =
        runTest {
            val env = newEnv()
            val currentDns = cloudflareDohDns()

            env.controller.evaluate(
                state = env.state,
                activeDns = currentDns,
                currentDnsSignature = dnsSignature(currentDns, overrideReason = null),
                networkScopeKey = env.fingerprint.scopeKey(),
                telemetry = dnsTelemetry(queries = 0, failures = 0),
            )
            env.controller.evaluate(
                state = env.state,
                activeDns = currentDns,
                currentDnsSignature = dnsSignature(currentDns, overrideReason = null),
                networkScopeKey = env.fingerprint.scopeKey(),
                telemetry =
                    dnsTelemetry(
                        queries = 1,
                        failures = 1,
                        lastDnsError = "resolver timeout at https://private-resolver.example/dns-query",
                    ),
            )

            val failoverTriggered =
                env.controller.evaluate(
                    state = env.state,
                    activeDns = currentDns,
                    currentDnsSignature = dnsSignature(currentDns, overrideReason = null),
                    networkScopeKey = env.fingerprint.scopeKey(),
                    telemetry =
                        dnsTelemetry(
                            queries = 2,
                            failures = 2,
                            lastDnsError = "resolver timeout at https://private-resolver.example/dns-query",
                        ),
                )

            val override = env.overrides.override.value
            assertTrue(failoverTriggered)
            assertNotNull(override)
            assertEquals("vpn_encrypted_dns_auto_failover: timeout", override?.reason)
            assertTrue(override?.toActiveDnsSettings() != currentDns)
            assertTrue(env.state.attemptedPathKeys.contains(currentDns.toEncryptedDnsPathCandidate()!!.pathKey()))
        }

    @Test
    fun `successful dns response resets failure counter`() =
        runTest {
            val env = newEnv()
            val currentDns = cloudflareDohDns()
            val signature = dnsSignature(currentDns, overrideReason = null)

            env.controller.evaluate(
                state = env.state,
                activeDns = currentDns,
                currentDnsSignature = signature,
                networkScopeKey = env.fingerprint.scopeKey(),
                telemetry = dnsTelemetry(queries = 0, failures = 0),
            )
            env.controller.evaluate(
                state = env.state,
                activeDns = currentDns,
                currentDnsSignature = signature,
                networkScopeKey = env.fingerprint.scopeKey(),
                telemetry = dnsTelemetry(queries = 1, failures = 1, lastDnsError = "resolver timeout"),
            )
            env.controller.evaluate(
                state = env.state,
                activeDns = currentDns,
                currentDnsSignature = signature,
                networkScopeKey = env.fingerprint.scopeKey(),
                telemetry = dnsTelemetry(queries = 2, failures = 1, lastDnsError = null),
            )

            val failoverTriggered =
                env.controller.evaluate(
                    state = env.state,
                    activeDns = currentDns,
                    currentDnsSignature = signature,
                    networkScopeKey = env.fingerprint.scopeKey(),
                    telemetry = dnsTelemetry(queries = 3, failures = 2, lastDnsError = "resolver timeout"),
                )

            assertFalse(failoverTriggered)
            assertNull(env.overrides.override.value)
        }

    @Test
    fun `dns counter restart resets failure sequence and baselines`() =
        runTest {
            val env = newEnv()
            val currentDns = cloudflareDohDns()
            val signature = dnsSignature(currentDns, overrideReason = null)

            evaluateDns(env, currentDns, signature, dnsTelemetry(queries = 10, failures = 2))
            evaluateDns(
                env,
                currentDns,
                signature,
                dnsTelemetry(queries = 11, failures = 3, lastDnsError = "resolver timeout"),
            )
            evaluateDns(env, currentDns, signature, dnsTelemetry(queries = 0, failures = 0))

            val firstAfterRestart =
                evaluateDns(
                    env,
                    currentDns,
                    signature,
                    dnsTelemetry(queries = 1, failures = 1, lastDnsError = "resolver timeout"),
                )
            val secondAfterRestart =
                evaluateDns(
                    env,
                    currentDns,
                    signature,
                    dnsTelemetry(queries = 2, failures = 2, lastDnsError = "resolver timeout"),
                )

            assertFalse(firstAfterRestart)
            assertTrue(secondAfterRestart)
            assertEquals(0L, env.state.pathStartQueries)
            assertEquals(0L, env.state.pathStartFailures)
        }
}

class VpnEncryptedDnsFailoverPathTest {
    @Test
    fun `controller persists preferred path after successful failover`() =
        runTest {
            val env = newEnv()
            val currentDns = cloudflareDohDns()
            val currentSignature = dnsSignature(currentDns, overrideReason = null)

            env.controller.evaluate(
                state = env.state,
                activeDns = currentDns,
                currentDnsSignature = currentSignature,
                networkScopeKey = env.fingerprint.scopeKey(),
                telemetry = dnsTelemetry(queries = 0, failures = 0),
            )
            env.controller.evaluate(
                state = env.state,
                activeDns = currentDns,
                currentDnsSignature = currentSignature,
                networkScopeKey = env.fingerprint.scopeKey(),
                telemetry = dnsTelemetry(queries = 1, failures = 1, lastDnsError = "resolver timeout"),
            )
            env.controller.evaluate(
                state = env.state,
                activeDns = currentDns,
                currentDnsSignature = currentSignature,
                networkScopeKey = env.fingerprint.scopeKey(),
                telemetry = dnsTelemetry(queries = 2, failures = 2, lastDnsError = "resolver timeout"),
            )

            val override = requireNotNull(env.overrides.override.value)
            val failedOverDns = override.toActiveDnsSettings()
            val failedOverSignature = dnsSignature(failedOverDns, override.reason)
            env.controller.evaluate(
                state = env.state,
                activeDns = failedOverDns,
                currentDnsSignature = failedOverSignature,
                networkScopeKey = env.fingerprint.scopeKey(),
                telemetry = dnsTelemetry(queries = 1, failures = 0),
            )
            env.controller.evaluate(
                state = env.state,
                activeDns = failedOverDns,
                currentDnsSignature = failedOverSignature,
                networkScopeKey = env.fingerprint.scopeKey(),
                telemetry = dnsTelemetry(queries = 2, failures = 0),
            )

            val preferredPath =
                env.preferredPaths.getPreferredPath(env.fingerprint.scopeKey())
            assertEquals(failedOverDns, preferredPath?.toActiveDnsSettings())
            assertTrue(env.state.currentPathPersisted)
        }

    @Test
    fun `controller stops retrying when all candidates are exhausted`() =
        runTest {
            val env = newEnv()
            val currentDns = cloudflareDohDns()
            val signature = dnsSignature(currentDns, overrideReason = null)

            env.controller.evaluate(
                state = env.state,
                activeDns = currentDns,
                currentDnsSignature = signature,
                networkScopeKey = env.fingerprint.scopeKey(),
                telemetry = dnsTelemetry(queries = 0, failures = 0),
            )
            buildEncryptedDnsCandidatePlan(currentDns).forEach { candidate ->
                env.state.attemptedPathKeys += candidate.pathKey()
            }

            env.controller.evaluate(
                state = env.state,
                activeDns = currentDns,
                currentDnsSignature = signature,
                networkScopeKey = env.fingerprint.scopeKey(),
                telemetry = dnsTelemetry(queries = 1, failures = 1, lastDnsError = "resolver timeout"),
            )
            val failoverTriggered =
                env.controller.evaluate(
                    state = env.state,
                    activeDns = currentDns,
                    currentDnsSignature = signature,
                    networkScopeKey = env.fingerprint.scopeKey(),
                    telemetry = dnsTelemetry(queries = 2, failures = 2, lastDnsError = "resolver timeout"),
                )

            assertFalse(failoverTriggered)
            assertTrue(env.state.exhausted)
            assertNull(env.overrides.override.value)
        }

    @Test
    fun `catastrophic dns error on first query triggers immediate failover`() =
        runTest {
            val env = newEnv()
            val currentDns = cloudflareDohDns()
            val signature = dnsSignature(currentDns, overrideReason = null)

            env.controller.evaluate(
                state = env.state,
                activeDns = currentDns,
                currentDnsSignature = signature,
                networkScopeKey = env.fingerprint.scopeKey(),
                telemetry = dnsTelemetry(queries = 0, failures = 0),
            )

            // Single failure with catastrophic error and low query count should trigger immediately
            val failoverTriggered =
                env.controller.evaluate(
                    state = env.state,
                    activeDns = currentDns,
                    currentDnsSignature = signature,
                    networkScopeKey = env.fingerprint.scopeKey(),
                    telemetry =
                        dnsTelemetry(
                            queries = 1,
                            failures = 1,
                            lastDnsError = "Connection reset by peer (os error 104)",
                        ),
                )

            assertTrue(failoverTriggered)
            assertNotNull(env.overrides.override.value)
        }

    @Test
    fun `non-catastrophic dns error on first query does not trigger immediate failover`() =
        runTest {
            val env = newEnv()
            val currentDns = cloudflareDohDns()
            val signature = dnsSignature(currentDns, overrideReason = null)

            env.controller.evaluate(
                state = env.state,
                activeDns = currentDns,
                currentDnsSignature = signature,
                networkScopeKey = env.fingerprint.scopeKey(),
                telemetry = dnsTelemetry(queries = 0, failures = 0),
            )

            // Single failure with non-catastrophic error should NOT trigger immediately
            val failoverTriggered =
                env.controller.evaluate(
                    state = env.state,
                    activeDns = currentDns,
                    currentDnsSignature = signature,
                    networkScopeKey = env.fingerprint.scopeKey(),
                    telemetry =
                        dnsTelemetry(
                            queries = 1,
                            failures = 1,
                            lastDnsError = "resolver timeout",
                        ),
                )

            assertFalse(failoverTriggered)
            assertNull(env.overrides.override.value)
        }

    @Test
    fun `isCatastrophicDnsError classifies known patterns`() {
        val controller =
            VpnEncryptedDnsFailoverController(
                resolverOverrideStore = TestResolverOverrideStore(),
                networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
                networkDnsBlockedPathStore = TestNetworkDnsBlockedPathStore(),
                networkFingerprintProvider = TestNetworkFingerprintProvider(sampleFingerprint()),
            )
        assertTrue(controller.isCatastrophicDnsError("Connection reset by peer (os error 104)"))
        assertTrue(controller.isCatastrophicDnsError("Connection refused"))
        assertTrue(controller.isCatastrophicDnsError("Operation not permitted (os error 1)"))
        assertTrue(controller.isCatastrophicDnsError("Broken pipe"))
        assertFalse(controller.isCatastrophicDnsError("resolver timeout"))
        assertFalse(controller.isCatastrophicDnsError("tls handshake failed"))
        assertFalse(controller.isCatastrophicDnsError(""))
    }

    @Test
    fun `stale ODoH config never fails over to a non-oblivious resolver`() =
        runTest {
            // DNS-07 P1-1 regression: the PoC switched to adguard/doh here.
            val env = newEnv()
            val odoh =
                activeDnsSettings(
                    dnsMode = "encrypted",
                    dnsProviderId = "custom",
                    dnsIp = "",
                    encryptedDns =
                        EncryptedDnsConfigInput(
                            protocol = "odoh",
                            bootstrapIps = listOf("203.0.113.10"),
                            odohProxyUrl = "https://proxy.example.test/proxy",
                            odohProxyOperatorId = "ProxyNet",
                            odohTargetHost = "target.example.test",
                            odohTargetPath = "/dns-query",
                            odohTargetOperatorId = "TargetNet",
                            odohConfigSource = "custom_bytes",
                            odohConfigsHex = "00aa",
                            odohConfigsRetrievedAtSecs = 1_700_000_000L,
                            odohConfigsTtlSecs = 86_400L,
                        ),
                )
            assertTrue(odoh.isOdoh)
            val stale = "ODoH config material is stale: now=1700100000, expires_at=1700086400"

            suspend fun observe(
                queries: Long,
                failures: Long,
                error: String?,
            ) = env.controller.evaluate(
                env.state,
                odoh,
                dnsSignature(odoh, overrideReason = null),
                env.fingerprint.scopeKey(),
                dnsTelemetry(queries, failures, error),
            )
            observe(0, 0, null)
            repeat(4) { assertFalse(observe((it + 1) * 10L, (it + 1).toLong(), stale)) }
            assertFalse(observe(50, 5, "Connection reset by peer"))
            assertNull(env.overrides.override.value)
            assertTrue(env.blockedPaths.getBlockedPathKeys(env.fingerprint.scopeKey()).isEmpty())
        }

    @Test
    fun `local tunnel DNS failures do not change the resolver`() =
        runTest {
            for (error in listOf(
                "all synthetic DNS mappings are leased by active flows",
                "all synthetic network addresses have already been issued in this tunnel session",
                "dns worker queue full",
                "response buffer smaller than request",
            )) {
                val env = newEnv()
                val dns = cloudflareDohDns()

                suspend fun observe(
                    queries: Long,
                    failures: Long,
                    error: String?,
                ) = env.controller.evaluate(
                    env.state,
                    dns,
                    dnsSignature(dns, null),
                    env.fingerprint.scopeKey(),
                    dnsTelemetry(queries, failures, error),
                )
                observe(0, 0, null)
                repeat(3) { assertFalse(error, observe((it + 1) * 10L, (it + 1).toLong(), error)) }
                assertNull(error, env.overrides.override.value)
                assertEquals(error, 0, env.state.consecutiveFailureEvents)
            }
        }

    @Test
    fun `unapplied network changes cannot use the previous sessions DNS failures`() =
        runTest {
            val env = newEnv()
            val dns = cloudflareDohDns()
            val signature = dnsSignature(dns, null)
            val previousScope = env.fingerprint.scopeKey()
            val cellular = env.fingerprint.copy(transport = "cellular")
            env.controller.evaluate(env.state, dns, signature, previousScope, dnsTelemetry(0, 0))
            env.fingerprintProvider.fingerprint = cellular

            assertFalse(
                env.controller.evaluate(
                    env.state,
                    dns,
                    signature,
                    previousScope,
                    dnsTelemetry(2, 2, "resolver timeout"),
                ),
            )
            assertNull(env.overrides.override.value)
            assertTrue(env.blockedPaths.getBlockedPathKeys(previousScope).isEmpty())
            assertTrue(env.blockedPaths.getBlockedPathKeys(cellular.scopeKey()).isEmpty())
        }

    @Test
    fun `portal timeouts preserve the resolver until fresh failures after login`() =
        runTest {
            val env = newEnv()
            val dns = cloudflareDohDns()
            val captive = env.fingerprint.copy(networkValidated = false, captivePortalDetected = true)
            val signature = dnsSignature(dns, null)

            suspend fun observe(
                scope: String,
                queries: Long,
                failures: Long,
            ) = env.controller.evaluate(
                env.state,
                dns,
                signature,
                scope,
                dnsTelemetry(queries, failures, "resolver timeout"),
            )

            env.fingerprintProvider.fingerprint = captive
            observe(captive.scopeKey(), 10, 0)
            assertFalse(observe(captive.scopeKey(), 11, 1))
            assertFalse(observe(captive.scopeKey(), 12, 2))
            assertNull(env.overrides.override.value)
            assertTrue(env.blockedPaths.getBlockedPathKeys(captive.scopeKey()).isEmpty())

            env.fingerprintProvider.fingerprint = env.fingerprint
            val validatedScope = env.fingerprint.scopeKey()
            assertFalse(observe(validatedScope, 12, 2))
            assertFalse(observe(validatedScope, 13, 3))
            assertTrue(observe(validatedScope, 14, 4))
            assertEquals(
                validatedScope,
                env.overrides.override.value
                    ?.networkScopeKey,
            )
        }

    @Test
    fun `failover override is scoped to the live network`() =
        runTest {
            val env = newEnv()
            val dns = cloudflareDohDns()

            suspend fun observe(
                queries: Long,
                failures: Long,
                error: String?,
            ) = env.controller.evaluate(
                env.state,
                dns,
                dnsSignature(dns, null),
                env.fingerprint.scopeKey(),
                dnsTelemetry(queries, failures, error),
            )
            observe(10, 0, null)
            assertFalse(observe(11, 1, "Timeout: resolver timed out"))
            assertTrue(observe(12, 2, "Timeout: resolver timed out"))
            assertEquals(
                env.fingerprint.scopeKey(),
                env.overrides.override.value
                    ?.networkScopeKey,
            )
            assertTrue(env.blockedPaths.getBlockedPathKeys(env.fingerprint.scopeKey()).isNotEmpty())
        }
}

class VpnEncryptedDnsProxyFailoverTest {
    @Test
    fun `proxy peer errors do not change resolver or persist a blocked endpoint`() =
        runTest {
            for (error in listOf(
                "SniBlocked: Connection reset by peer",
                "Connect: SOCKS5 negotiation failed",
                "Timeout: resolver timed out",
                "Tls: unexpected EOF",
                "Tls: handshake failed",
                "Broken pipe",
            )) {
                val env = newEnv()
                val dns = cloudflareDohDns()

                suspend fun observe(
                    queries: Long,
                    failures: Long,
                    error: String?,
                ) = env.controller.evaluate(
                    env.state,
                    dns,
                    dnsSignature(dns, null),
                    env.fingerprint.scopeKey(),
                    dnsTelemetry(queries, failures, error),
                    source = DnsTelemetrySource(usesSharedProxy = true),
                )
                observe(0, 0, null)
                repeat(3) { assertFalse(observe((it + 1).toLong(), (it + 1).toLong(), error)) }
                assertNull(env.overrides.override.value)
                assertTrue(env.blockedPaths.getBlockedPathKeys(env.fingerprint.scopeKey()).isEmpty())
                assertEquals(0, env.state.consecutiveFailureEvents)
                assertFalse(observe(4, 4, "Http: unexpected status 403"))
                assertTrue(observe(5, 5, "Http: unexpected status 403"))
                assertNotNull(env.overrides.override.value)
            }
        }

    @Test
    fun `proxy endpoint certificate errors still fail over and persist block`() =
        runTest {
            val env = newEnv()
            val dns = cloudflareDohDns()

            suspend fun observe(
                queries: Long,
                failures: Long,
                error: String?,
            ) = env.controller.evaluate(
                env.state,
                dns,
                dnsSignature(dns, null),
                env.fingerprint.scopeKey(),
                dnsTelemetry(queries, failures, error),
                source = DnsTelemetrySource(usesSharedProxy = true),
            )
            observe(0, 0, null)
            assertFalse(observe(1, 1, "Tls: invalid peer certificate"))
            assertTrue(observe(2, 2, "Tls: invalid peer certificate"))
            assertNotNull(env.overrides.override.value)
            assertTrue(env.blockedPaths.getBlockedPathKeys(env.fingerprint.scopeKey()).isNotEmpty())
        }

    @Test
    fun `proxy DNS decode errors still select a fallback endpoint`() =
        runTest {
            val env = newEnv()
            val dns = cloudflareDohDns()

            suspend fun observe(
                queries: Long,
                failures: Long,
                error: String?,
            ) = env.controller.evaluate(
                env.state,
                dns,
                dnsSignature(dns, null),
                env.fingerprint.scopeKey(),
                dnsTelemetry(queries, failures, error),
                source = DnsTelemetrySource(usesSharedProxy = true),
            )
            observe(0, 0, null)
            assertFalse(observe(1, 1, "Decode: invalid DNS response"))
            assertTrue(observe(2, 2, "Decode: invalid DNS response"))
            assertNotNull(env.overrides.override.value)
        }

    @Test
    fun `local strict proxy timeout remains eligible for endpoint failover`() =
        runTest {
            val env = newEnv()
            val dns = cloudflareDohDns().copy(routeThroughProxy = false)
            val resolution = sampleResolution(com.poyka.ripdpi.data.status.Mode.VPN, activeDns = dns)
            val strict =
                ValidatedSplitStrictDnsPolicy.build(
                    activeDns = dns,
                    routingSnapshot =
                        com.poyka.ripdpi.service.routing.destination.DestinationRoutingPolicySnapshot.Available(
                            com.poyka.ripdpi.core.routing
                                .DestinationRoutingPolicy(rules = emptyList(), canonicalDigest = ""),
                        ),
                    underlayDnsServers = emptyList(),
                )
            val ready =
                RuntimeTunnelReadyEvidence(
                    resolution.requestedConfiguration.tunnelInput,
                    false,
                    dns,
                    strict,
                    "interface",
                )
            assertTrue(ready.encryptedDnsUsesProxy)

            suspend fun observe(
                queries: Long,
                failures: Long,
                error: String?,
            ) = env.controller.evaluate(
                env.state,
                dns,
                dnsSignature(dns, null),
                env.fingerprint.scopeKey(),
                dnsTelemetry(queries, failures, error),
                source = DnsTelemetrySource(usesSharedProxy = ready.encryptedDnsUsesSharedProxy),
            )
            observe(0, 0, null)
            assertFalse(observe(1, 1, "Timeout: resolver timed out"))
            assertTrue(observe(2, 2, "Timeout: resolver timed out"))
            assertNotNull(env.overrides.override.value)
        }
}

private fun newEnv(): EncryptedDnsFailoverTestEnv {
    val overrides = TestResolverOverrideStore()
    val preferredPaths = TestNetworkDnsPathPreferenceStore()
    val blockedPaths = TestNetworkDnsBlockedPathStore()
    val fingerprint = sampleFingerprint()
    val fingerprintProvider = TestNetworkFingerprintProvider(fingerprint)
    val clock = TestServiceClock(now = 123L)
    return EncryptedDnsFailoverTestEnv(
        clock = clock,
        fingerprintProvider = fingerprintProvider,
        controller =
            VpnEncryptedDnsFailoverController(
                resolverOverrideStore = overrides,
                networkDnsPathPreferenceStore = preferredPaths,
                networkDnsBlockedPathStore = blockedPaths,
                networkFingerprintProvider = fingerprintProvider,
                clock = clock,
            ),
        state = VpnEncryptedDnsFailoverState(),
        overrides = overrides,
        preferredPaths = preferredPaths,
        blockedPaths = blockedPaths,
        fingerprint = fingerprint,
    )
}

private fun cloudflareDohDns() =
    activeDnsSettings(
        dnsMode = "encrypted",
        dnsProviderId = DnsProviderCloudflare,
        dnsIp = "1.1.1.1",
        encryptedDns =
            EncryptedDnsConfigInput(
                protocol = EncryptedDnsProtocolDoh,
                host = "cloudflare-dns.com",
                port = 443,
                tlsServerName = "cloudflare-dns.com",
                bootstrapIps = listOf("1.1.1.1", "1.0.0.1"),
                dohUrl = "https://cloudflare-dns.com/dns-query",
            ),
    )

private fun dnsTelemetry(
    queries: Long,
    failures: Long,
    lastDnsError: String? = null,
    resolverFailures: Long = failures,
) = NativeRuntimeSnapshot(
    source = "tunnel",
    state = "running",
    health = "healthy",
    dnsQueriesTotal = queries,
    dnsFailuresTotal = failures,
    dnsResolverFailuresTotal = resolverFailures,
    lastDnsError = lastDnsError,
)

private suspend fun evaluateDns(
    env: EncryptedDnsFailoverTestEnv,
    currentDns: com.poyka.ripdpi.data.dns.ActiveDnsSettings,
    signature: String,
    telemetry: NativeRuntimeSnapshot,
): Boolean =
    env.controller.evaluate(
        state = env.state,
        activeDns = currentDns,
        currentDnsSignature = signature,
        networkScopeKey = env.fingerprint.scopeKey(),
        telemetry = telemetry,
    )

private data class EncryptedDnsFailoverTestEnv(
    val controller: VpnEncryptedDnsFailoverController,
    val state: VpnEncryptedDnsFailoverState,
    val overrides: TestResolverOverrideStore,
    val preferredPaths: TestNetworkDnsPathPreferenceStore,
    val blockedPaths: TestNetworkDnsBlockedPathStore,
    val fingerprint: com.poyka.ripdpi.data.network.NetworkFingerprint,
    val fingerprintProvider: TestNetworkFingerprintProvider,
    val clock: TestServiceClock,
)
