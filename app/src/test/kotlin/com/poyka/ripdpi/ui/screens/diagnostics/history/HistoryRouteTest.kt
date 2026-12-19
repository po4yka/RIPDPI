package com.poyka.ripdpi.ui.screens.diagnostics.history

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.poyka.ripdpi.platform.AndroidStringResolver
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import com.poyka.ripdpi.ui.feature.diagnostics.testDiagnosticsUiCoreSupport
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class HistoryRouteTest {
    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `route initializes the view model once`() {
        val diagnosticsBootstrapper = FakeHistoryDiagnosticsBootstrapper()
        val viewModel = createHistoryViewModel(diagnosticsBootstrapper = diagnosticsBootstrapper)
        val recomposeTrigger = mutableIntStateOf(0)

        composeRule.setContent {
            recomposeTrigger.intValue
            RipDpiTheme {
                HistoryRoute(
                    onBack = {},
                    onOpenConnection = {},
                    onOpenDiagnostics = {},
                    viewModel = viewModel,
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) { diagnosticsBootstrapper.initializeCalls == 1 }

        composeRule.runOnUiThread {
            recomposeTrigger.intValue += 1
        }
        composeRule.waitForIdle()

        assertEquals(1, diagnosticsBootstrapper.initializeCalls)
    }

    private fun createHistoryViewModel(
        diagnosticsBootstrapper: FakeHistoryDiagnosticsBootstrapper = FakeHistoryDiagnosticsBootstrapper(),
    ): HistoryViewModel {
        val coreSupport = testDiagnosticsUiCoreSupport()
        return HistoryViewModel(
            diagnosticsHistorySource = FakeDiagnosticsHistorySource(),
            historyDetailLoader = FakeHistoryDetailLoader(),
            diagnosticsBootstrapper = diagnosticsBootstrapper,
            dispatchers = historyDispatchers(),
            historyUiStateFactory =
                HistoryUiStateFactory(
                    coreSupport = coreSupport,
                    diagnosticsSessionDetailUiMapper = testHistorySessionDetailUiMapper(coreSupport),
                    connectionDetailUiFactory =
                        HistoryConnectionDetailUiFactory(
                            stringResolver =
                                AndroidStringResolver(
                                    ApplicationProvider.getApplicationContext(),
                                ),
                            coreSupport = coreSupport,
                        ),
                ),
        )
    }
}
