package com.poyka.ripdpi.service.vpn.route

import android.os.Build
import com.poyka.ripdpi.data.network.VpnRouteCallbackState
import com.poyka.ripdpi.data.network.VpnRouteConsistency
import com.poyka.ripdpi.data.network.VpnRouteFamilyIpv4
import com.poyka.ripdpi.data.network.VpnRouteLifecycleState
import com.poyka.ripdpi.data.network.VpnRouteObservationConvergenceMillis
import com.poyka.ripdpi.data.network.VpnRouteOwnerVerification
import com.poyka.ripdpi.service.routing.app.VpnAppRoutingPlan
import com.poyka.ripdpi.service.vpn.tunnel.VpnProfileInterface
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelNetworkParameters
import com.poyka.ripdpi.service.vpn.tunnel.testRouteTunIdentity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnRouteLifecycleReceiptStoreTest {
    @Test
    fun `route receipt derives own package exclusion from the applied routing plan`() {
        val ownPackage = "com.poyka.ripdpi"
        val disallowStore = VpnRouteLifecycleReceiptStore()
        disallowStore.beginTestGeneration(
            appRoutingPlan = VpnAppRoutingPlan.Disallow(setOf(ownPackage)),
            ownPackage = ownPackage,
        )
        val allowOnlyStore = VpnRouteLifecycleReceiptStore()
        allowOnlyStore.beginTestGeneration(
            appRoutingPlan = VpnAppRoutingPlan.AllowOnly(setOf(ownPackage)),
            ownPackage = ownPackage,
        )

        assertEquals(true, disallowStore.capture().lifecycle?.ownPackageExcluded)
        assertEquals(false, allowOnlyStore.capture().lifecycle?.ownPackageExcluded)
    }

    @Test
    fun `route receipt reports exclusion when allow only omits own package`() {
        val store = VpnRouteLifecycleReceiptStore()
        store.beginTestGeneration(
            appRoutingPlan = VpnAppRoutingPlan.AllowOnly(setOf("com.example.browser")),
            ownPackage = "com.poyka.ripdpi",
        )

        assertEquals(true, store.capture().lifecycle?.ownPackageExcluded)
    }

    @Test
    fun `profile receipt names only the address and DNS families that the Builder installs`() {
        val store = VpnRouteLifecycleReceiptStore()
        store.beginIntended(
            ipv6Enabled = true,
            dns = "1.1.1.1",
            appRoutingPlan = VpnAppRoutingPlan.Disallow(setOf("com.poyka.ripdpi")),
            ownPackage = "com.poyka.ripdpi",
            networkParameters = VpnTunnelNetworkParameters(),
            apiLevel = Build.VERSION_CODES.Q,
            profileInterface =
                VpnProfileInterface(listOf("1.1.1.1", "2606:4700::1111"), listOf("0.0.0.0/0"), true, 1280),
        )

        val receipt = store.capture().lifecycle
        // AllowedIPs route only IPv4, so the Builder installs no IPv6 address and no IPv6 DNS server.
        assertEquals(listOf(VpnRouteFamilyIpv4), receipt?.intendedDefaultRouteFamilies)
        assertEquals(listOf(VpnRouteFamilyIpv4), receipt?.addressFamilies)
        assertEquals(listOf(VpnRouteFamilyIpv4), receipt?.dnsServerFamilies)
    }

    @Test
    fun `forwarding outcome is correlated to current lifecycle generation`() {
        val store = VpnRouteLifecycleReceiptStore()
        val generation = store.beginTestGeneration()
        store.markEstablished(generation, testRouteTunIdentity)

        store.recordForwardingOutcome(generation, "cross_layer_return_observed", terminal = false, revision = 1L)

        assertEquals("cross_layer_return_observed", store.capture().forwardingOutcome)
        assertEquals(generation, store.capture().forwardingLifecycleGeneration)
        assertEquals(false, store.capture().forwardingTerminal)
        store.recordForwardingOutcome(generation - 1L, "tun_ingress_no_upstream", terminal = true, revision = 2L)
        assertEquals("cross_layer_return_observed", store.capture().forwardingOutcome)
    }

    @Test
    fun `older forwarding poll cannot overwrite newer terminal evidence`() {
        val store = VpnRouteLifecycleReceiptStore()
        val generation = store.beginTestGeneration()
        store.markEstablished(generation, testRouteTunIdentity)

        store.recordForwardingOutcome(generation, "tun_ingress_no_upstream", terminal = true, revision = 2L)
        store.recordForwardingOutcome(generation, "no_flow", terminal = false, revision = 1L)

        assertEquals("tun_ingress_no_upstream", store.capture().forwardingOutcome)
        assertEquals(true, store.capture().forwardingTerminal)
    }

    @Test
    fun `newer healthy forwarding poll clears a recovered terminal failure`() {
        val store = VpnRouteLifecycleReceiptStore()
        val generation = store.beginTestGeneration()
        store.markEstablished(generation, testRouteTunIdentity)

        store.recordForwardingOutcome(generation, "tun_ingress_no_upstream", terminal = true, revision = 1L)
        store.recordForwardingOutcome(generation, "cross_layer_return_observed", terminal = false, revision = 2L)

        assertEquals("cross_layer_return_observed", store.capture().forwardingOutcome)
        assertEquals(false, store.capture().forwardingTerminal)
    }

    @Test
    fun `awaiting callback becomes timed out after bounded convergence window`() {
        var nowNanos = 1L
        val store = VpnRouteLifecycleReceiptStore { nowNanos }
        val generation = store.beginTestGeneration()
        store.markEstablished(generation, testRouteTunIdentity)

        nowNanos += (VpnRouteObservationConvergenceMillis - 1_000L) * 1_000_000L
        store.recordForwardingOutcome(generation, "no_flow", terminal = false, revision = 1L)
        assertEquals(1_000L, store.convergenceRefreshDelayMillis())
        nowNanos += 1_000L * 1_000_000L

        assertEquals(VpnRouteCallbackState.TimedOut, store.capture().callbackState)
    }

    @Test
    fun `published lifecycle evidence reports bounded freshness`() {
        val store = VpnRouteLifecycleReceiptStore()
        store.beginTestGeneration()

        assertEquals("fresh", store.capture().evidenceAgeBand)
    }

    @Test
    fun `network available before replacement intent cannot satisfy replacement evidence`() {
        val store = VpnRouteLifecycleReceiptStore()
        val previousGeneration = store.beginTestGeneration()
        store.markEstablished(previousGeneration, testRouteTunIdentity)
        store.observeAvailable("vpn-old")

        val replacementGeneration = store.beginTestGeneration()
        store.markEstablished(replacementGeneration, testRouteTunIdentity)
        store.observeVerifiedCapabilities("vpn-old")
        store.observeDefaultRoutes("vpn-old", setOf(VpnRouteFamilyIpv4), testRouteTunIdentity)

        assertEquals(replacementGeneration, store.capture().lifecycle?.generation)
        assertEquals(VpnRouteCallbackState.Awaiting, store.capture().callbackState)
    }

    @Test
    fun `late loss of previous vpn keeps a partial replacement awaiting`() {
        val store = VpnRouteLifecycleReceiptStore()
        val previousGeneration = store.beginTestGeneration()
        store.markEstablished(previousGeneration, testRouteTunIdentity)
        store.observeVerifiedNetworkShape("vpn-old")

        val replacementGeneration = store.beginTestGeneration()
        store.markEstablished(replacementGeneration, testRouteTunIdentity)
        store.observeVerifiedCapabilities("vpn-new")
        store.observeLost("vpn-old")

        val evidence = store.capture()
        assertEquals(replacementGeneration, evidence.lifecycle?.generation)
        assertEquals(VpnRouteCallbackState.Awaiting, evidence.callbackState)
        assertEquals(null, evidence.vpnPresent)
    }

    @Test
    fun `new intent replaces a closed generation as current lifecycle evidence`() {
        val store = VpnRouteLifecycleReceiptStore()
        val closedGeneration = store.beginTestGeneration()
        store.markEstablished(closedGeneration, testRouteTunIdentity)
        store.markEnded(closedGeneration, VpnRouteLifecycleState.Closed)

        val intendedGeneration = store.beginTestGeneration()

        assertEquals(intendedGeneration, store.lifecycleReceipt?.generation)
        assertEquals(VpnRouteLifecycleState.Intended, store.lifecycleReceipt?.state)
    }

    @Test
    fun `callback publishes complete evidence only after capabilities and routes correlate`() {
        val store = VpnRouteLifecycleReceiptStore()
        val generation = store.beginTestGeneration()
        store.markEstablished(generation, testRouteTunIdentity)

        store.observeCapabilities(
            networkKey = "vpn-a",
            hasInternet = true,
            validated = true,
            captivePortal = false,
            ownerVerification = VpnRouteOwnerVerification.Verified,
        )
        assertEquals(VpnRouteCallbackState.Awaiting, store.capture().callbackState)

        store.observeDefaultRoutes(
            networkKey = "vpn-a",
            families = setOf(VpnRouteFamilyIpv4),
            tunIdentity = testRouteTunIdentity,
        )

        val evidence = store.capture()
        assertEquals(VpnRouteCallbackState.Complete, evidence.callbackState)
        assertEquals(VpnRouteConsistency.Consistent, evidence.routeConsistency)
        assertEquals(true, evidence.vpnPresent)
        assertEquals(true, evidence.validated)
        assertEquals(listOf(VpnRouteFamilyIpv4), evidence.observedDefaultRouteFamilies)
        assertEquals(VpnRouteOwnerVerification.Verified, evidence.ownerVerification)
    }

    @Test
    fun `identical route restored after loss invalidates the previous callback revision`() {
        val store = VpnRouteLifecycleReceiptStore()
        val generation = store.beginTestGeneration()
        store.markEstablished(generation, testRouteTunIdentity)
        store.observeVerifiedNetworkShape("vpn-a")
        val initialEvidence = store.capture()
        assertEquals(VpnRouteCallbackState.Complete, initialEvidence.callbackState)
        val initialRevision = requireNotNull(initialEvidence.callbackRevision)

        store.observeLost("vpn-a")
        assertEquals(VpnRouteCallbackState.Lost, store.capture().callbackState)
        store.observeVerifiedNetworkShape("vpn-a")

        val restoredEvidence = store.capture()
        assertEquals(VpnRouteCallbackState.Complete, restoredEvidence.callbackState)
        assertEquals(initialEvidence.observedDefaultRouteFamilies, restoredEvidence.observedDefaultRouteFamilies)
        val restoredRevision = requireNotNull(restoredEvidence.callbackRevision)
        assertTrue(
            "Restored revision $restoredRevision must invalidate the previous revision $initialRevision",
            restoredRevision > initialRevision,
        )
    }

    @Test
    fun `validation-only callback retains routes in the current generation`() {
        val store = VpnRouteLifecycleReceiptStore()
        val generation = store.beginTestGeneration()
        store.markEstablished(generation, testRouteTunIdentity)
        store.observeVerifiedNetworkShape("vpn-a")
        val initialRevision = requireNotNull(store.capture().callbackRevision)

        store.observeCapabilities(
            networkKey = "vpn-a",
            hasInternet = true,
            validated = false,
            captivePortal = false,
            ownerVerification = VpnRouteOwnerVerification.Verified,
        )

        val evidence = store.capture()
        assertEquals(VpnRouteCallbackState.Complete, evidence.callbackState)
        assertEquals(VpnRouteConsistency.Consistent, evidence.routeConsistency)
        assertEquals(false, evidence.validated)
        assertEquals(listOf(VpnRouteFamilyIpv4), evidence.observedDefaultRouteFamilies)
        assertEquals(initialRevision + 1L, evidence.callbackRevision)
    }

    @Test
    fun `route-only handover retains validation and publishes a new revision`() {
        val store = VpnRouteLifecycleReceiptStore()
        val generation = store.beginTestGeneration()
        store.markEstablished(generation, testRouteTunIdentity)
        store.observeVerifiedNetworkShape("vpn-a")
        val initialRevision = store.capture().callbackRevision

        store.observeDefaultRoutes(
            networkKey = "vpn-a",
            families = emptySet(),
            tunIdentity = testRouteTunIdentity,
        )

        val handover = store.capture()
        assertEquals(VpnRouteCallbackState.Complete, handover.callbackState)
        assertEquals(VpnRouteConsistency.Mismatch, handover.routeConsistency)
        assertEquals(true, handover.validated)
        assertEquals(requireNotNull(initialRevision) + 1L, handover.callbackRevision)
    }
}

private fun VpnRouteLifecycleReceiptStore.observeVerifiedCapabilities(networkKey: Any) {
    observeCapabilities(
        networkKey = networkKey,
        hasInternet = true,
        validated = true,
        captivePortal = false,
        ownerVerification = VpnRouteOwnerVerification.Verified,
    )
}

private fun VpnRouteLifecycleReceiptStore.observeVerifiedNetworkShape(networkKey: Any) {
    observeVerifiedCapabilities(networkKey)
    observeDefaultRoutes(networkKey, setOf(VpnRouteFamilyIpv4), testRouteTunIdentity)
}

private fun VpnRouteLifecycleReceiptStore.beginTestGeneration(
    appRoutingPlan: VpnAppRoutingPlan = VpnAppRoutingPlan.Disallow(setOf("com.poyka.ripdpi")),
    ownPackage: String = "com.poyka.ripdpi",
): Long =
    beginIntended(
        ipv6Enabled = false,
        dns = "1.1.1.1",
        appRoutingPlan = appRoutingPlan,
        ownPackage = ownPackage,
        networkParameters = VpnTunnelNetworkParameters(),
        apiLevel = Build.VERSION_CODES.Q,
    )
