package com.poyka.ripdpi.ui.screens.status

import com.poyka.ripdpi.activities.ConnectionRuntimeState
import com.poyka.ripdpi.activities.MainUiInputs
import com.poyka.ripdpi.activities.PermissionRuntimeState
import com.poyka.ripdpi.activities.buildAppliedConfigurationUiState
import com.poyka.ripdpi.activities.message
import com.poyka.ripdpi.data.dns.DnsModeEncrypted
import com.poyka.ripdpi.data.runtime.state.AppliedRuntimeConfiguration
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplyReason
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationDns
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationSelection
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationStrategy
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.platform.AndroidStringResolver
import com.poyka.ripdpi.ui.screens.diagnostics.state.summary
import com.poyka.ripdpi.ui.screens.settings.HostPackCatalogUiState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppliedRuntimeSummaryTest {
    @Test fun `halted failed replacement retains pending and history without reconnect confirmation`() {
        val selection = RuntimeConfigurationSelection("native")
        val applied = previousApplication(selection)
        val attempt =
            com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationAttempt(
                "failed-runtime",
                1,
                Mode.VPN,
                selection,
                RuntimeConfigurationApplyReason.UserReconnect,
                originalIntent =
                    com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent.Activation(
                        com.poyka.ripdpi.data
                            .testPauseAuthority()
                            .reserveStart(Mode.VPN),
                    ),
                catalogGeneration = 0,
            )
        val base =
            MainUiInputs(
                com.poyka.ripdpi.data.AppSettingsSerializer.defaultValue,
                com.poyka.ripdpi.data.status.AppStatus.Running to Mode.VPN,
                ConnectionRuntimeState(),
                com.poyka.ripdpi.data
                    .ServiceTelemetrySnapshot(),
                PermissionRuntimeState(),
                com.poyka.ripdpi.service.vpn.killswitch
                    .AndroidHardKillSwitchSnapshot(),
                emptyList(),
                HostPackCatalogUiState(),
                com.poyka.ripdpi.data.runtime.evidence
                    .StrategyPackRuntimeState(),
                null,
                applications =
                    mapOf(
                        Mode.VPN to
                            com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplication
                                .Applied(applied),
                    ),
                pendingConfigurations =
                    mapOf(
                        Mode.VPN to
                            com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationPendingStatus.SavedChangesPending,
                    ),
            )
        val strings = AndroidStringResolver(RuntimeEnvironment.getApplication())
        assertTrue(buildAppliedConfigurationUiState(base, strings).confirmation != null)
        val failed =
            base.copy(
                statusAndMode = com.poyka.ripdpi.data.status.AppStatus.Halted to Mode.VPN,
                applications =
                    mapOf(
                        Mode.VPN to
                            com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplication.Failed(
                                attempt,
                                applied,
                                com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplyFailure.RuntimeRejected,
                            ),
                    ),
            )
        val view = buildAppliedConfigurationUiState(failed, strings)
        assertTrue(view.visible)
        assertTrue(view.pending)
        assertTrue(view.previous)
        org.junit.Assert.assertNull(view.confirmation)
        val applying =
            base.copy(
                applications =
                    mapOf(
                        Mode.VPN to
                            com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplication
                                .Applying(attempt, applied),
                    ),
            )
        org.junit.Assert.assertNull(buildAppliedConfigurationUiState(applying, strings).confirmation)
    }

    @Test fun `unconfirmed configuration explains itself without showing the panel while stopped`() {
        val running =
            MainUiInputs(
                com.poyka.ripdpi.data.AppSettingsSerializer.defaultValue,
                com.poyka.ripdpi.data.status.AppStatus.Running to Mode.VPN,
                ConnectionRuntimeState(),
                com.poyka.ripdpi.data
                    .ServiceTelemetrySnapshot(),
                PermissionRuntimeState(),
                com.poyka.ripdpi.service.vpn.killswitch
                    .AndroidHardKillSwitchSnapshot(),
                emptyList(),
                HostPackCatalogUiState(),
                com.poyka.ripdpi.data.runtime.evidence
                    .StrategyPackRuntimeState(),
                null,
            )
        val strings = AndroidStringResolver(RuntimeEnvironment.getApplication())

        val view = buildAppliedConfigurationUiState(running, strings)
        val halted =
            buildAppliedConfigurationUiState(
                running.copy(statusAndMode = com.poyka.ripdpi.data.status.AppStatus.Halted to Mode.VPN),
                strings,
            )

        org.junit.Assert.assertEquals("Configuration unconfirmed", view.status)
        assertTrue(view.visible)
        assertTrue(view.message.orEmpty().startsWith("The running connection has not confirmed"))
        assertFalse(halted.visible)
    }

    @Test
    fun `DoT and custom strategy are factual and unrecognized transport never leaks raw input`() {
        val selection =
            RuntimeConfigurationSelection(
                "native",
                transport = "private-endpoint-or-token",
                relayKind = "warp",
                profileId = "private-profile-id",
            )
        val applied =
            AppliedRuntimeConfiguration(
                "runtime",
                1,
                1,
                Mode.VPN,
                selection,
                selection,
                RuntimeConfigurationDns(DnsModeEncrypted, "custom", "dot"),
                RuntimeConfigurationStrategy(true, custom = true),
                RuntimeConfigurationApplyReason.InitialStart,
            )
        val summary = confirmedRuntimeSummary(applied, AndroidStringResolver(RuntimeEnvironment.getApplication()))
        assertTrue(summary.contains("WARP"))
        assertTrue(summary.contains("DoT"))
        assertFalse(summary.contains("DoH"))
        assertTrue(summary.contains("Custom"))
        assertFalse(summary.contains("private-endpoint-or-token"))
        assertFalse(summary.contains("private-profile-id"))
    }

    private fun previousApplication(selection: RuntimeConfigurationSelection) =
        AppliedRuntimeConfiguration(
            "old-runtime",
            1,
            1,
            Mode.VPN,
            selection,
            selection,
            RuntimeConfigurationDns("plain", "system"),
            RuntimeConfigurationStrategy(false),
            RuntimeConfigurationApplyReason.InitialStart,
        )
}
