package com.poyka.ripdpi.service.routing.app

import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.strategy.DhtMitigationModeBypass
import com.poyka.ripdpi.data.strategy.DhtMitigationModeDropWarn
import com.poyka.ripdpi.data.strategy.DhtTriggerCidrsCatalog
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnDhtMitigationPolicyTest {
    @Test
    fun `bypass mode returns excluded routes when route exclusion is supported`() =
        runTest {
            val settings =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setDhtMitigationMode(DhtMitigationModeBypass)
                    .build()
            val policy =
                DefaultVpnDhtMitigationPolicy(
                    catalogProvider =
                        FakeDhtTriggerCidrsCatalogProvider(
                            DhtTriggerCidrsCatalog(
                                cidrs = listOf("134.195.196.0/22", "62.210.0.0/17"),
                            ),
                        ),
                )

            val plan = policy.buildPlan(settings = settings, supportsRouteExclusion = true)

            assertEquals(
                listOf(
                    VpnExcludedRoute("134.195.196.0", 22),
                    VpnExcludedRoute("62.210.0.0", 17),
                ),
                plan.excludedRoutes,
            )
            assertNull(plan.warningMessage)
        }

    @Test
    fun `drop warn mode emits warning without excluded routes`() =
        runTest {
            val settings =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setDhtMitigationMode(DhtMitigationModeDropWarn)
                    .build()
            val policy =
                DefaultVpnDhtMitigationPolicy(
                    catalogProvider = FakeDhtTriggerCidrsCatalogProvider(DhtTriggerCidrsCatalog(cidrs = listOf("a"))),
                )

            val plan = policy.buildPlan(settings = settings, supportsRouteExclusion = true)

            assertTrue(plan.excludedRoutes.isEmpty())
            assertTrue(plan.warningMessage?.contains("drop+warn") == true)
        }

    @Test
    fun `full tunnel mode suppresses dht mitigation`() =
        runTest {
            val settings =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setFullTunnelMode(true)
                    .setDhtMitigationMode(DhtMitigationModeBypass)
                    .build()
            val policy =
                DefaultVpnDhtMitigationPolicy(
                    catalogProvider =
                        FakeDhtTriggerCidrsCatalogProvider(
                            DhtTriggerCidrsCatalog(cidrs = listOf("134.195.196.0/22")),
                        ),
                )

            val plan = policy.buildPlan(settings = settings, supportsRouteExclusion = true)

            assertTrue(plan.excludedRoutes.isEmpty())
            assertNull(plan.warningMessage)
        }
}

private class FakeDhtTriggerCidrsCatalogProvider(
    private val catalog: DhtTriggerCidrsCatalog,
) : DhtTriggerCidrsCatalogProvider {
    override fun load(): DhtTriggerCidrsCatalog = catalog
}
