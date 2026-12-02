package com.poyka.ripdpi.ui.screens.status.lifecycle

import com.poyka.ripdpi.activities.FakeAppSettingsRepository
import com.poyka.ripdpi.diagnostics.evidence.runtime.crash.CrashReport
import com.poyka.ripdpi.diagnostics.evidence.runtime.crash.CrashReportReader
import com.poyka.ripdpi.platform.permissions.PermissionStatus
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class MainStartupSideEffectsCoordinatorTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `start loads pending crash report`() =
        runTest {
            val repository = FakeAppSettingsRepository()
            val crashFile =
                tempFolder
                    .newFolder("crash-reports")
                    .resolve("crash_latest.json")
            crashFile.writeText("{}", Charsets.UTF_8)
            val reader = CrashReportReader(tempFolder.root)
            val coordinator = MainStartupSideEffectsCoordinator(repository, reader)
            val batteryOptimizationStatus = MutableStateFlow(PermissionStatus.Granted)
            val loadedReport = CompletableDeferred<CrashReport>()

            coordinator.start(
                scope = backgroundScope,
                batteryOptimizationStatus = batteryOptimizationStatus,
                isBatteryBannerDismissed = { false },
            ) { report ->
                loadedReport.complete(report)
            }

            val report = loadedReport.await()

            assertEquals("", report.exceptionClass)
        }

    @Test
    fun `start clears dismissed battery banner when optimization becomes required`() =
        runTest {
            val repository =
                FakeAppSettingsRepository(
                    AppSettings
                        .newBuilder()
                        .setBatteryBannerDismissed(true)
                        .build(),
                )
            val reader = CrashReportReader(tempFolder.root)
            val coordinator = MainStartupSideEffectsCoordinator(repository, reader)

            coordinator.start(
                scope = this,
                batteryOptimizationStatus =
                    flowOf(
                        PermissionStatus.Granted,
                        PermissionStatus.RequiresSettings,
                    ),
                isBatteryBannerDismissed = { true },
            ) {}

            advanceUntilIdle()

            assertFalse(repository.snapshot().batteryBannerDismissed)
        }

    @Test
    fun `start ignores missing crash report`() =
        runTest {
            val repository = FakeAppSettingsRepository()
            val reader = CrashReportReader(tempFolder.root)
            val coordinator = MainStartupSideEffectsCoordinator(repository, reader)
            var callbackCalls = 0

            coordinator.start(
                scope = backgroundScope,
                batteryOptimizationStatus = MutableStateFlow(PermissionStatus.Granted),
                isBatteryBannerDismissed = { false },
            ) {
                callbackCalls += 1
            }

            advanceUntilIdle()

            assertEquals(0, callbackCalls)
        }

    @Test
    fun `repeated requires settings emissions clear battery banner only once`() =
        runTest {
            val repository =
                FakeAppSettingsRepository(
                    AppSettings
                        .newBuilder()
                        .setBatteryBannerDismissed(true)
                        .build(),
                )
            val reader = CrashReportReader(tempFolder.root)
            val coordinator = MainStartupSideEffectsCoordinator(repository, reader)

            coordinator.start(
                scope = this,
                batteryOptimizationStatus =
                    flowOf(
                        PermissionStatus.RequiresSettings,
                        PermissionStatus.RequiresSettings,
                    ),
                isBatteryBannerDismissed = { true },
            ) {}

            advanceUntilIdle()

            assertFalse(repository.snapshot().batteryBannerDismissed)
        }
}
