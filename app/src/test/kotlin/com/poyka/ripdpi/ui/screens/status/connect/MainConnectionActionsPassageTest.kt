package com.poyka.ripdpi.ui.screens.status.connect

import com.poyka.ripdpi.activities.FakeServiceController
import com.poyka.ripdpi.activities.FakeServiceStateStore
import com.poyka.ripdpi.activities.FakeStringResolver
import com.poyka.ripdpi.activities.FakeTrafficStatsReader
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.platform.SystemAppClock
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import com.poyka.ripdpi.ui.feature.home.ConnectionRuntimeState
import com.poyka.ripdpi.ui.feature.home.MainEffect
import com.poyka.ripdpi.ui.feature.home.MainUiState
import com.poyka.ripdpi.ui.screens.status.MainMutationRunner
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MainConnectionActionsPassageTest {
    @get:Rule val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `an external provider leaves no scene`() =
        runTest {
            val settings = AppSettingsSerializer.defaultValue
            val actions = { hasProvider: Boolean ->
                MainConnectionActions(
                    mutations =
                        MainMutationRunner(
                            this,
                            MutableSharedFlow<MainEffect>(),
                            clock = SystemAppClock,
                        ) { MainUiState() },
                    serviceController = FakeServiceController(),
                    serviceStateStore = FakeServiceStateStore(),
                    trafficStatsReader = FakeTrafficStatsReader(),
                    stringResolver = FakeStringResolver(),
                    currentSettings = { settings },
                    runtimeState = ConnectionRuntimeStateReducer(MutableStateFlow(ConnectionRuntimeState())),
                    refreshPermissionSnapshot = {},
                    hasExternalProvider = { hasProvider },
                )
            }

            assertNotNull(actions(false).buildApproachSummary(settings, Mode.VPN, emptyList()).passage)
            assertNull(actions(true).buildApproachSummary(settings, Mode.VPN, emptyList()).passage)
        }
}
