package com.poyka.ripdpi.ui.screens.settings.routes.split

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import com.poyka.ripdpi.activities.FakeAppSettingsRepository
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupType
import com.poyka.ripdpi.data.subscription.singbox.PackageRoutingAction
import com.poyka.ripdpi.data.subscription.singbox.PackageRoutingRule
import com.poyka.ripdpi.data.subscription.singbox.PackageRoutingRuleOrigin
import com.poyka.ripdpi.proxyimport.FakeProxyGroupRepository
import com.poyka.ripdpi.service.routing.app.InstalledPackagesProvider
import com.poyka.ripdpi.service.routing.app.SplitTunnelMode
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import com.poyka.ripdpi.ui.screens.settings.routes.InstalledAppCatalog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SplitTunnelViewModelTest {
    @get:Rule val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `server bypass rules are added to the user list only on request`() =
        runTest {
            val settings =
                FakeAppSettingsRepository(
                    AppSettingsSerializer.defaultValue
                        .toBuilder()
                        .setSplitTunnelMode(SplitTunnelMode.Exclude)
                        .addSplitTunnelPackages("app.mine")
                        .build(),
                )
            val groups = FakeProxyGroupRepository()
            groups.add(
                subscription(
                    "app.mine" to PackageRoutingAction.BYPASS,
                    "app.bank" to PackageRoutingAction.BYPASS,
                    "app.absent" to PackageRoutingAction.BYPASS,
                    "app.tunneled" to PackageRoutingAction.VIA_TUN,
                ),
            )
            val viewModel = SplitTunnelViewModel(settings, installed("app.mine", "app.bank", "app.tunneled"), groups)

            val offered = viewModel.uiState.first { it.suggestedPackages.isNotEmpty() }

            assertEquals(setOf("app.bank"), offered.suggestedPackages)
            assertEquals(listOf("app.mine"), settings.snapshot().splitTunnelPackagesList)

            viewModel.addSuggestedPackages()

            val accepted =
                viewModel.uiState.first { it.suggestedPackages.isEmpty() && "app.bank" in it.selectedPackages }
            assertEquals(setOf("app.mine", "app.bank"), accepted.selectedPackages)

            viewModel.setMode(SplitTunnelMode.Include)
            viewModel.setSelectedPackages(setOf("app.mine"))
            val include =
                viewModel.uiState.first { it.mode == SplitTunnelMode.Include && it.selectedPackages.size == 1 }
            assertEquals(emptySet<String>(), include.suggestedPackages)
        }

    private fun installed(vararg packages: String): InstalledAppCatalog {
        val context = RuntimeEnvironment.getApplication()
        packages.forEach { name ->
            shadowOf(context.packageManager).installPackage(
                PackageInfo().apply {
                    packageName = name
                    applicationInfo = ApplicationInfo().apply { packageName = name }
                },
            )
        }
        return InstalledAppCatalog(
            context,
            object : InstalledPackagesProvider {
                override fun installedPackages(): Set<String> = packages.toSet()
            },
        )
    }

    private fun subscription(vararg rules: Pair<String, PackageRoutingAction>) =
        ProxyGroup(
            id = "subscription",
            name = "Subscription",
            type = ProxyGroupType.SUBSCRIPTION,
            order = 0,
            isSelector = false,
            packageRoutingRules =
                rules.map { (name, action) ->
                    PackageRoutingRule(name, action, PackageRoutingRuleOrigin.Subscription("subscription"))
                },
        )
}
