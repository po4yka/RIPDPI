package com.poyka.ripdpi.ui.journeys.settings.routing

import com.poyka.ripdpi.data.diagnostics.schema.policy.RememberedNetworkPolicyEntity
import com.poyka.ripdpi.data.diagnostics.store.RememberedNetworkPolicyStore
import com.poyka.ripdpi.data.network.NetworkFingerprintSummary
import com.poyka.ripdpi.data.network.RememberedNetworkPolicyJson
import com.poyka.ripdpi.data.network.RememberedNetworkPolicySource
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.integration.RipDpiKaspressoTest
import com.poyka.ripdpi.integration.automationLaunchIntent
import com.poyka.ripdpi.platform.AutomationDataPreset
import com.poyka.ripdpi.ui.journeys.waitWithTree
import com.poyka.ripdpi.ui.navigation.Route
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import javax.inject.Inject

@HiltAndroidTest
class RememberedNetworksKaspressoTest :
    RipDpiKaspressoTest(
        automationLaunchIntent(
            startRoute = Route.AdvancedSettings.stableRoute,
            dataPreset = AutomationDataPreset.SettingsReady,
        ),
    ) {
    @Inject
    lateinit var policyStore: RememberedNetworkPolicyStore

    @Test
    fun forgettingOneNetworkRemovesOnlyThatEntry() =
        run {
            var kept = 0L
            var forgotten = 0L
            step("Seed two remembered networks with synthetic fingerprints") {
                runBlocking {
                    policyStore.clearAll()
                    kept = remember("journey-fingerprint-kept")
                    forgotten = remember("journey-fingerprint-forgotten")
                }
            }
            step("Open remembered networks from advanced settings: both entries are listed") {
                with(RememberedNetworksEntryPage(composeRule)) {
                    awaitInspectEnabled()
                    click(inspect)
                }
                with(RememberedNetworksPage(composeRule)) {
                    awaitScreen()
                    require(card(kept))
                    require(card(forgotten))
                }
            }
            step("Forget one entry and confirm") {
                with(RememberedNetworksPage(composeRule)) {
                    click(delete(forgotten))
                    waitFor(deleteConfirm)
                    click(deleteConfirm)
                    waitGone(card(forgotten))
                    require(card(kept))
                }
                composeRule.waitWithTree("policy $forgotten was never deleted") {
                    val policies = runBlocking { policyStore.observePolicies().first() }
                    val ids = policies.map(RememberedNetworkPolicyEntity::id)
                    ids == listOf(kept)
                }
            }
            step("Leave and reopen: only the kept entry is listed") {
                composeRule.backTo(RememberedNetworksEntryPage(composeRule).screenTag)
                with(RememberedNetworksEntryPage(composeRule)) {
                    awaitScreen()
                    awaitInspectEnabled()
                    click(inspect)
                }
                with(RememberedNetworksPage(composeRule)) {
                    awaitScreen()
                    require(card(kept))
                    check(!exists(card(forgotten))) { "forgotten network $forgotten is listed again" }
                }
            }
        }

    private suspend fun remember(fingerprintHash: String): Long =
        policyStore
            .rememberValidatedPolicy(
                syntheticPolicy(fingerprintHash),
                RememberedNetworkPolicySource.STRATEGY_PROBE_MANUAL,
            ).id

    /** A policy with a made-up fingerprint hash; it names no real network. */
    private fun syntheticPolicy(fingerprintHash: String) =
        RememberedNetworkPolicyJson(
            fingerprintHash = fingerprintHash,
            mode = Mode.VPN.preferenceValue,
            summary =
                NetworkFingerprintSummary(
                    transport = "wifi",
                    networkState = "validated",
                    identityKind = "wifi",
                    privateDnsMode = "system",
                    dnsServerCount = 1,
                ),
            proxyConfigJson = "{}",
        )
}
