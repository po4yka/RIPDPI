package com.poyka.ripdpi.service.runtime.receipt

import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.dns.activeDnsSettings
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplyReason
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationAttempt
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationSelection
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.service.policy.applied.AppliedRuntimeConfigurationStore
import com.poyka.ripdpi.service.policy.applied.RuntimeStartEvidence
import com.poyka.ripdpi.service.policy.applied.RuntimeTunnelReadyEvidence
import com.poyka.ripdpi.service.policy.applied.dnsMaterial
import com.poyka.ripdpi.service.policy.applied.testRuntimeAppliedReceiptConsumer
import com.poyka.ripdpi.service.runtime.session.ProxyRuntimeSession
import com.poyka.ripdpi.service.runtime.session.VpnRuntimeSession
import com.poyka.ripdpi.service.session.config.RuntimeConfigurationIdentityFactory
import com.poyka.ripdpi.service.session.config.runtimeDnsSummary
import com.poyka.ripdpi.service.testsupport.sampleResolution
import com.poyka.ripdpi.service.vpn.dns.ValidatedSplitStrictDnsPolicy
import com.poyka.ripdpi.service.vpn.tunnel.vpnTunnelDnsPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeReadyReceiptFactoryTest {
    private val identities = RuntimeConfigurationIdentityFactory()
    private val factory = RuntimeReadyReceiptFactory(identities)

    @Test fun `forced encrypted resolver is confirmed from actual TUN receipt for native and provider`() {
        val resolution = sampleResolution(Mode.VPN)
        val tunnel =
            RuntimeTunnelReadyEvidence(
                resolution.requestedConfiguration.tunnelInput,
                true,
                vpnTunnelDnsPlan(resolution.activeDns, true).resolverDns,
                null,
                "interface",
            )
        val native = RuntimeStartEvidence.VpnSnapshot(proxy(), tunnel)
        val provider =
            RuntimeStartEvidence.ProviderReady(
                RuntimeConfigurationSelection("xray"),
                identities.capture(listOf("provider"), tunnel.dnsMaterial()),
                tunnel,
                null,
            )
        for (evidence in listOf(native, provider)) {
            val receipt = factory.build(VpnRuntimeSession("current"), resolution, evidence, 10, attempt(Mode.VPN))
            assertEquals(tunnel.resolverDns.runtimeDnsSummary(), receipt.configuration.dns)
            assertTrue(tunnel.resolverDns.isEncrypted)
            assertFalse(receipt.configuration.hasDestinationRules)
            val routed = resolution.copy(destinationRoutingDigest = "a".repeat(64))
            val updated = factory.build(VpnRuntimeSession("current"), routed, evidence, 11, attempt(Mode.VPN))
            assertTrue(updated.configuration.hasDestinationRules)
        }
    }

    @Test fun `DNS proxy attribution uses the consumed strict policy and force flag`() {
        val resolution = sampleResolution(Mode.VPN)
        val dns = resolution.activeDns.copy(routeThroughProxy = false)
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

        fun evidence(
            force: Boolean,
            proxy: Boolean,
            policy: ValidatedSplitStrictDnsPolicy?,
            shared: Boolean = false,
        ) = RuntimeTunnelReadyEvidence(
            resolution.requestedConfiguration.tunnelInput,
            force,
            dns.copy(routeThroughProxy = proxy),
            policy,
            "interface",
            shared,
        )
        assertFalse(evidence(false, false, null).encryptedDnsUsesProxy)
        assertTrue(evidence(true, false, null).encryptedDnsUsesProxy)
        assertTrue(evidence(false, true, null).encryptedDnsUsesProxy)
        assertTrue(evidence(false, false, strict).encryptedDnsUsesProxy)
        assertFalse(evidence(false, false, strict).encryptedDnsUsesSharedProxy)
        assertFalse(evidence(false, false, null, shared = true).encryptedDnsUsesSharedProxy)
        assertTrue(evidence(false, false, strict, shared = true).encryptedDnsUsesSharedProxy)
        assertTrue(evidence(true, false, null, shared = true).encryptedDnsUsesSharedProxy)
        assertTrue(evidence(false, true, null, shared = true).encryptedDnsUsesSharedProxy)
    }

    @Test fun `saved custom command does not label normalized consumed UI preferences custom`() {
        val settings =
            AppSettingsSerializer.defaultValue
                .toBuilder()
                .setEnableCmdSettings(
                    true,
                ).setCmdArgs("--port 1080")
                .build()
        val resolution = sampleResolution(Mode.Proxy, settings = settings, activeDns = settings.activeDnsSettings())
        assertTrue(resolution.requestedConfiguration.strategy.custom)
        val receipt = factory.build(ProxyRuntimeSession("current"), resolution, proxy(), 10, attempt(Mode.Proxy))
        assertFalse(receipt.configuration.strategy.custom)
    }

    @Test fun `consumed JSON command line remains custom despite saved UI settings`() {
        val resolution = sampleResolution(Mode.Proxy)
        val command =
            com.poyka.ripdpi.core
                .RipDpiProxyCmdPreferences("--port 1080")
        val evidence =
            RuntimeStartEvidence.ProxySnapshot(
                NativeRuntimeSnapshot("proxy", state = "running"),
                com.poyka.ripdpi.core
                    .RipDpiProxyJsonPreferences(command.toNativeConfigJson()),
                emptyList(),
                null,
            )
        val receipt = factory.build(ProxyRuntimeSession("current"), resolution, evidence, 10, attempt(Mode.Proxy))
        assertTrue(receipt.configuration.strategy.custom)
        assertTrue(receipt.configuration.strategy.enabled)
    }

    @Test fun `DNS only receipt preserves effective transport and acknowledges actual forced resolver`() =
        kotlinx.coroutines.test.runTest {
            val authority =
                com.poyka.ripdpi.data
                    .testPauseAuthority()
            val store =
                AppliedRuntimeConfigurationStore(
                    testRuntimeAppliedReceiptConsumer(
                        authority,
                    ),
                )
            val lifecycle = RuntimeConfigurationLifecycle(store, identities)
            val resolution = sampleResolution(Mode.VPN)
            val session = VpnRuntimeSession("current")
            session.captureOriginalAppliedIntent(
                com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
                    .Activation(authority.reserveStart(Mode.VPN)),
            )
            val tunnel =
                RuntimeTunnelReadyEvidence(
                    resolution.requestedConfiguration.tunnelInput,
                    true,
                    vpnTunnelDnsPlan(resolution.activeDns, true).resolverDns,
                    null,
                    "interface",
                )
            lifecycle.begin(session, resolution, "initial")
            lifecycle.ready(session, resolution, RuntimeStartEvidence.VpnSnapshot(proxy(), tunnel), 10, null)
            val before = requireNotNull(session.effectiveConfigurationIdentity)
            lifecycle.beginDns(session, resolution)
            lifecycle.dnsReady(session, 11, tunnel)
            assertTrue(before.transport.matches(requireNotNull(session.effectiveConfigurationIdentity).transport))
            assertEquals(tunnel.resolverDns.runtimeDnsSummary(), store.lastConfirmed(Mode.VPN)?.dns)
        }

    private fun proxy() =
        RuntimeStartEvidence.ProxySnapshot(
            NativeRuntimeSnapshot("proxy", state = "running"),
            RipDpiProxyUIPreferences(),
            emptyList(),
            null,
        )

    private fun attempt(mode: Mode) =
        RuntimeConfigurationAttempt(
            "current",
            1,
            mode,
            RuntimeConfigurationSelection("native"),
            RuntimeConfigurationApplyReason.InitialStart,
            originalIntent =
                com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
                    .Activation(
                        com.poyka.ripdpi.data
                            .testPauseAuthority()
                            .reserveStart(mode),
                    ),
            catalogGeneration = 0,
        )
}
