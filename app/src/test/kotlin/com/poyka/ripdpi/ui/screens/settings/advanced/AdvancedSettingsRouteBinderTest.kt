package com.poyka.ripdpi.ui.screens.settings.advanced

import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.strategy.AdaptiveMarkerBalanced
import com.poyka.ripdpi.data.strategy.CanonicalDefaultSplitMarker
import com.poyka.ripdpi.data.strategy.FakeOrderInterleaveRealFirst
import com.poyka.ripdpi.data.strategy.FakeSeqModeSequential
import com.poyka.ripdpi.data.strategy.TcpChainStepKind
import com.poyka.ripdpi.data.strategy.TcpChainStepModel
import com.poyka.ripdpi.data.warp.toWarpSettingsModel
import com.poyka.ripdpi.platform.hasExtendedPacketControls
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.ui.feature.settings.AdaptiveFakeTtlModeAdaptive
import com.poyka.ripdpi.ui.feature.settings.DesyncCoreUiState
import com.poyka.ripdpi.ui.feature.settings.FakeTransportUiState
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.feature.settings.toUiState
import com.poyka.ripdpi.ui.screens.settings.advanced.handlers.optionHandlers
import com.poyka.ripdpi.ui.screens.settings.advanced.handlers.textHandlers
import com.poyka.ripdpi.ui.screens.settings.advanced.handlers.toggleHandlers
import com.poyka.ripdpi.ui.screens.settings.advanced.mutation.manualSplitMarkerFallback
import com.poyka.ripdpi.ui.screens.settings.advanced.mutation.parseOptionalRangeValue
import com.poyka.ripdpi.ui.screens.settings.main.SettingsEffect
import com.poyka.ripdpi.ui.screens.settings.main.SettingsMutation
import com.poyka.ripdpi.ui.screens.settings.main.SettingsNoticeTone
import com.poyka.ripdpi.ui.screens.settings.options.ActivationWindowDimension
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedOptionSetting
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedTextSetting
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedToggleSetting
import com.poyka.ripdpi.ui.screens.settings.options.StrategyPackPin
import com.poyka.ripdpi.ui.screens.settings.options.defaultValue
import com.poyka.ripdpi.ui.theme.state.WarningBannerTone
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdvancedSettingsRouteBinderTest {
    @Test
    fun `OOB setting rejects characters outside the byte range without changing settings`() {
        var stored =
            AppSettingsSerializer.defaultValue
                .toBuilder()
                .setOobData("z")
                .build()
        val binder =
            AdvancedSettingsBinder { _, _, transform ->
                stored = stored.toBuilder().apply(transform).build()
            }

        for (value in listOf("\u0100", "Ж", "ab")) {
            binder.onTextConfirmed(AdvancedTextSetting.OobData, value, SettingsUiState())
            assertEquals("z", stored.oobData)
        }
        for (value in listOf("", "\u0000", "\u007f", "\u0080", "\u00ff")) {
            binder.onTextConfirmed(AdvancedTextSetting.OobData, value, SettingsUiState())
            assertEquals(value, stored.oobData)
        }
    }

    @Test
    fun `explicit WARP preset selection stores the effective enable state`() {
        val presets = listOf("off", "random", "quic_imitation", "tls_imitation", "dns_imitation", "custom")
        for (preset in presets) {
            val recorder = RecordingSettingsMutations()
            val binder = AdvancedSettingsBinder(recorder::updateSetting)
            binder.onOptionSelected(
                setting = AdvancedOptionSetting.WarpAmneziaPreset,
                value = preset,
                uiState = SettingsUiState(),
            )

            val stored = recorder.singleUpdate().settings
            val expected = preset !in setOf("off", "random")
            assertEquals(preset, stored.warpAmneziaPreset)
            assertEquals(preset, expected, stored.warpAmneziaEnabled)
            assertEquals(expected, stored.toWarpSettingsModel().amnezia.enabled)
        }
    }

    @Test
    fun `restored WebSocket SNI override shows until it is turned off and leaves no cover name`() {
        var stored =
            AppSettingsSerializer.defaultValue
                .toBuilder()
                .setWsTunnelAllowInsecureSni(true)
                .build()
        assertFalse(stored.toUiState().autolearn.wsTunnelInsecureSniActive)
        stored = stored.toBuilder().setWsTunnelFakeSni("cover.example").build()
        assertTrue(stored.toUiState().autolearn.wsTunnelInsecureSniActive)

        AdvancedSettingsBinder { _, _, transform -> stored = stored.toBuilder().apply(transform).build() }
            .onToggleChanged(AdvancedToggleSetting.WsTunnelAllowInsecureSni, enabled = false)

        assertFalse(stored.toUiState().autolearn.wsTunnelInsecureSniActive)
        assertEquals("", stored.wsTunnelFakeSni)
    }

    @Test
    fun `strategy pack options and UDP reload after an unrelated edit`() {
        var stored = AppSettingsSerializer.defaultValue
        assertTrue(stored.toUiState().proxy.udpAssociateEnabled)
        val binder =
            AdvancedSettingsBinder { _, _, transform -> stored = stored.toBuilder().apply(transform).build() }
        val pin = StrategyPackPin("pack-a", "2026.1")

        binder.onOptionSelected(AdvancedOptionSetting.StrategyPackRefreshPolicy, "manual", SettingsUiState())
        binder.onOptionSelected(AdvancedOptionSetting.StrategyPackChannel, "beta", SettingsUiState())
        binder.onOptionSelected(AdvancedOptionSetting.StrategyPackPin, pin.encode(), SettingsUiState())
        binder.onToggleChanged(AdvancedToggleSetting.UdpAssociate, enabled = false)
        binder.onToggleChanged(AdvancedToggleSetting.DiagnosticsMonitorEnabled, enabled = false)

        val state = stored.toUiState()
        assertFalse(state.proxy.udpAssociateEnabled)
        assertEquals("manual", state.strategyPacks.refreshPolicy)
        assertEquals("beta", state.strategyPacks.channel)
        assertEquals("pack-a", state.strategyPacks.pinnedPackId)
        assertEquals("2026.1", state.strategyPacks.pinnedPackVersion)

        binder.onOptionSelected(AdvancedOptionSetting.StrategyPackPin, "", SettingsUiState())
        assertEquals("", stored.strategyPackPinnedId)
        assertEquals("", stored.strategyPackPinnedVersion)
    }

    @Test
    fun `toggle handler registry covers the settings available in this edition`() {
        val expected =
            AdvancedToggleSetting.entries.filter { hasExtendedPacketControls || it != AdvancedToggleSetting.Md5Sig }
        assertEquals(expected.toSet(), toggleHandlers.keys)
    }

    @Test
    fun `text handler registry covers every text setting`() {
        assertEquals(AdvancedTextSetting.entries.toSet(), textHandlers.keys)
    }

    @Test
    fun `option handler registry covers every option setting`() {
        assertEquals(
            AdvancedOptionSetting.entries.toSet() -
                setOf(
                    AdvancedOptionSetting.AppRoutingPolicyMode,
                    AdvancedOptionSetting.DhtMitigationMode,
                ),
            optionHandlers.keys,
        )
    }

    // -- mapNoticeEffect --

    @Test
    fun `mapNoticeEffect maps Info tone`() {
        val effect =
            SettingsEffect.Notice(
                title = R.string.notice_fake_tls_reset_title,
                message = R.string.notice_fake_tls_reset_message,
                tone = SettingsNoticeTone.Info,
            )

        val result = mapNoticeEffect(effect)

        assertEquals(R.string.notice_fake_tls_reset_title, result.title)
        assertEquals(R.string.notice_fake_tls_reset_message, result.message)
        assertEquals(WarningBannerTone.Info, result.tone)
    }

    @Test
    fun `mapNoticeEffect maps Warning tone`() {
        val effect =
            SettingsEffect.Notice(
                title = R.string.notice_pin_key_lost_title,
                message = R.string.notice_pin_key_lost_message,
                tone = SettingsNoticeTone.Warning,
            )

        assertEquals(WarningBannerTone.Warning, mapNoticeEffect(effect).tone)
    }

    @Test
    fun `mapNoticeEffect maps Error tone`() {
        val effect =
            SettingsEffect.Notice(
                title = R.string.ws_tunnel_worker_save_failed_title,
                message = R.string.notice_pin_key_lost_message,
                tone = SettingsNoticeTone.Error,
            )

        assertEquals(WarningBannerTone.Error, mapNoticeEffect(effect).tone)
    }

    // -- parseOptionalRangeValue --

    @Test
    fun `parseOptionalRangeValue parses valid long`() {
        assertEquals(42L, parseOptionalRangeValue("42"))
    }

    @Test
    fun `parseOptionalRangeValue trims whitespace`() {
        assertEquals(7L, parseOptionalRangeValue("  7  "))
    }

    @Test
    fun `parseOptionalRangeValue returns null for empty string`() {
        assertNull(parseOptionalRangeValue(""))
    }

    @Test
    fun `parseOptionalRangeValue returns null for whitespace-only`() {
        assertNull(parseOptionalRangeValue("   "))
    }

    @Test
    fun `parseOptionalRangeValue returns null for non-numeric`() {
        assertNull(parseOptionalRangeValue("abc"))
    }

    // -- manualSplitMarkerFallback --

    @Test
    fun `manualSplitMarkerFallback returns marker when not adaptive`() {
        val uiState = SettingsUiState(desync = DesyncCoreUiState(splitMarker = "2"))

        assertEquals("2", manualSplitMarkerFallback(uiState))
    }

    @Test
    fun `manualSplitMarkerFallback falls back to default for adaptive marker`() {
        val uiState = SettingsUiState(desync = DesyncCoreUiState(splitMarker = "auto(balanced)"))

        assertEquals(CanonicalDefaultSplitMarker, manualSplitMarkerFallback(uiState))
    }

    @Test
    fun `binder toggles diagnostics monitor`() {
        val recorder = RecordingSettingsMutations()
        val binder = AdvancedSettingsBinder(recorder::updateSetting)

        binder.onToggleChanged(AdvancedToggleSetting.DiagnosticsMonitorEnabled, enabled = false)

        val update = recorder.singleUpdate()
        assertEquals("diagnosticsMonitorEnabled", update.key)
        assertEquals("false", update.value)
        assertFalse(update.settings.diagnosticsMonitorEnabled)
    }

    @Test
    fun `binder normalizes adaptive fallback cache prefix`() {
        val recorder = RecordingSettingsMutations()
        val binder = AdvancedSettingsBinder(recorder::updateSetting)

        binder.onTextConfirmed(
            setting = AdvancedTextSetting.AdaptiveFallbackCachePrefixV4,
            value = "64",
            uiState = SettingsUiState(),
        )

        val update = recorder.singleUpdate()
        assertEquals("adaptiveFallbackCachePrefixV4", update.key)
        assertEquals("32", update.value)
        assertEquals(32, update.settings.adaptiveFallbackCachePrefixV4)
    }

    @Test
    fun `binder ignores invalid numeric text input`() {
        val recorder = RecordingSettingsMutations()
        val binder = AdvancedSettingsBinder(recorder::updateSetting)

        binder.onTextConfirmed(
            setting = AdvancedTextSetting.ProxyPort,
            value = "abc",
            uiState = SettingsUiState(),
        )

        assertTrue(recorder.updates.isEmpty())
    }

    @Test
    fun `binder clears custom ttl when default ttl input is blank`() {
        val recorder = RecordingSettingsMutations()
        val binder = AdvancedSettingsBinder(recorder::updateSetting)

        binder.onTextConfirmed(
            setting = AdvancedTextSetting.DefaultTtl,
            value = "",
            uiState = SettingsUiState(),
        )

        val update = recorder.singleUpdate()
        assertEquals("defaultTtl", update.key)
        assertFalse(update.settings.customTtl)
        assertEquals(0, update.settings.defaultTtl)
    }

    @Test
    fun `binder normalizes quic fake host input`() {
        val recorder = RecordingSettingsMutations()
        val binder = AdvancedSettingsBinder(recorder::updateSetting)

        binder.onTextConfirmed(
            setting = AdvancedTextSetting.QuicFakeHost,
            value = " Video.Example.Test ",
            uiState = SettingsUiState(),
        )

        val update = recorder.singleUpdate()
        assertEquals("quicFakeHost", update.key)
        assertEquals("video.example.test", update.value)
        assertEquals("video.example.test", update.settings.quicFakeHost)
    }

    @Test
    fun `binder switches adaptive fake ttl mode to adaptive using current bounds`() {
        val recorder = RecordingSettingsMutations()
        val binder = AdvancedSettingsBinder(recorder::updateSetting)
        val uiState =
            SettingsUiState(
                fake =
                    FakeTransportUiState(
                        fakeTtl = 17,
                        adaptiveFakeTtlMin = 4,
                        adaptiveFakeTtlMax = 19,
                    ),
            )

        binder.onOptionSelected(
            setting = AdvancedOptionSetting.AdaptiveFakeTtlMode,
            value = AdaptiveFakeTtlModeAdaptive,
            uiState = uiState,
        )

        val update = recorder.singleUpdate()
        assertEquals("adaptiveFakeTtlEnabled", update.key)
        assertTrue(update.settings.adaptiveFakeTtlEnabled)
        assertEquals(-1, update.settings.adaptiveFakeTtlDelta)
        assertEquals(4, update.settings.adaptiveFakeTtlMin)
        assertEquals(19, update.settings.adaptiveFakeTtlMax)
        assertEquals(17, update.settings.adaptiveFakeTtlFallback)
    }

    @Test
    fun `binder normalizes primary tcp fake flags through visual editor`() {
        val recorder = RecordingSettingsMutations()
        val binder = AdvancedSettingsBinder(recorder::updateSetting)
        val uiState =
            SettingsUiState(
                desync =
                    DesyncCoreUiState(
                        tcpChainSteps =
                            persistentListOf(
                                TcpChainStepModel(TcpChainStepKind.TlsRec, "extlen"),
                                TcpChainStepModel(TcpChainStepKind.Fake, "host+1"),
                            ),
                    ),
            )

        binder.onOptionSelected(
            setting = AdvancedOptionSetting.TcpFlagsSet,
            value = "18",
            uiState = uiState,
        )

        val update = recorder.singleUpdate()
        assertEquals("tcpFlagsSet", update.key)
        assertEquals("syn|ack", update.value)
        assertEquals("syn|ack", update.settings.tcpChainStepsList[1].tcpFlagsSet)
    }

    @Test
    fun `binder ignores tcp flag edits when visual editor is unsupported`() {
        val recorder = RecordingSettingsMutations()
        val binder = AdvancedSettingsBinder(recorder::updateSetting)
        val uiState = multidisorderUiState()

        binder.onOptionSelected(
            setting = AdvancedOptionSetting.TcpFlagsOrigSet,
            value = "psh|urg",
            uiState = uiState,
        )

        assertTrue(recorder.updates.isEmpty())
    }

    @Test
    fun `binder updates primary fake ordering through visual editor`() {
        val recorder = RecordingSettingsMutations()
        val binder = AdvancedSettingsBinder(recorder::updateSetting)
        val uiState =
            SettingsUiState(
                desync =
                    DesyncCoreUiState(
                        tcpChainSteps =
                            persistentListOf(
                                TcpChainStepModel(TcpChainStepKind.TlsRec, "extlen"),
                                TcpChainStepModel(TcpChainStepKind.FakeSplit, "host+1"),
                            ),
                    ),
            )

        binder.onOptionSelected(
            setting = AdvancedOptionSetting.FakeOrder,
            value = "2",
            uiState = uiState,
        )

        val update = recorder.singleUpdate()
        assertEquals("fakeOrder", update.key)
        assertEquals(FakeOrderInterleaveRealFirst, update.value)
        assertEquals(FakeOrderInterleaveRealFirst, update.settings.tcpChainStepsList[1].fakeOrder)
    }

    @Test
    fun `binder ignores fake ordering edits when visual editor is unsupported`() {
        val recorder = RecordingSettingsMutations()
        val binder = AdvancedSettingsBinder(recorder::updateSetting)
        val uiState = multidisorderUiState()

        binder.onOptionSelected(
            setting = AdvancedOptionSetting.FakeSeqMode,
            value = "sequential",
            uiState = uiState,
        )

        assertTrue(recorder.updates.isEmpty())
    }

    @Test
    fun `binder ignores hostfake altorder changes without midhost`() {
        val recorder = RecordingSettingsMutations()
        val binder = AdvancedSettingsBinder(recorder::updateSetting)
        val uiState =
            SettingsUiState(
                desync =
                    DesyncCoreUiState(
                        tcpChainSteps =
                            persistentListOf(
                                TcpChainStepModel(
                                    kind = TcpChainStepKind.HostFake,
                                    marker = "endhost+8",
                                    fakeSeqMode = FakeSeqModeSequential,
                                ),
                            ),
                    ),
            )

        binder.onOptionSelected(
            setting = AdvancedOptionSetting.FakeOrder,
            value = "1",
            uiState = uiState,
        )

        assertTrue(recorder.updates.isEmpty())
    }

    @Test
    fun `binder preserves saved seqovl when desync method is replayed`() {
        val recorder = RecordingSettingsMutations()
        val binder = AdvancedSettingsBinder(recorder::updateSetting)
        val uiState =
            SettingsUiState(
                desync =
                    DesyncCoreUiState(
                        desyncMethod = TcpChainStepKind.SeqOverlap.wireName,
                        tcpChainSteps =
                            persistentListOf(
                                TcpChainStepModel(TcpChainStepKind.TlsRec, "extlen"),
                                TcpChainStepModel(
                                    kind = TcpChainStepKind.SeqOverlap,
                                    marker = "midsld",
                                    overlapSize = 16,
                                    fakeMode = "profile",
                                ),
                            ),
                        splitMarker = "midsld",
                    ),
            )

        binder.onOptionSelected(
            setting = AdvancedOptionSetting.DesyncMethod,
            value = TcpChainStepKind.SeqOverlap.wireName,
            uiState = uiState,
        )

        val update = recorder.singleUpdate()
        assertEquals("desyncMethod", update.key)
        assertEquals(TcpChainStepKind.SeqOverlap.wireName, update.value)
        assertEquals("seqovl", update.settings.tcpChainStepsList[1].kind)
        assertEquals("midsld", update.settings.tcpChainStepsList[1].marker)
        assertEquals(16, update.settings.tcpChainStepsList[1].overlapSize)
        assertEquals("profile", update.settings.tcpChainStepsList[1].fakeMode)
    }

    @Test
    fun `binder does not rewrite multidisorder chain through visual desync picker`() {
        val recorder = RecordingSettingsMutations()
        val binder = AdvancedSettingsBinder(recorder::updateSetting)
        val uiState = multidisorderUiState()

        binder.onOptionSelected(
            setting = AdvancedOptionSetting.DesyncMethod,
            value = TcpChainStepKind.MultiDisorder.wireName,
            uiState = uiState,
        )

        assertTrue(recorder.updates.isEmpty())
    }

    @Test
    fun `binder does not rewrite multidisorder chain through split marker text input`() {
        val recorder = RecordingSettingsMutations()
        val binder = AdvancedSettingsBinder(recorder::updateSetting)

        binder.onTextConfirmed(
            setting = AdvancedTextSetting.SplitMarker,
            value = "host+2",
            uiState = multidisorderUiState(),
        )

        assertTrue(recorder.updates.isEmpty())
    }

    @Test
    fun `binder does not rewrite multidisorder chain through adaptive split preset`() {
        val recorder = RecordingSettingsMutations()
        val binder = AdvancedSettingsBinder(recorder::updateSetting)

        binder.onOptionSelected(
            setting = AdvancedOptionSetting.AdaptiveSplitPreset,
            value = AdaptiveMarkerBalanced,
            uiState = multidisorderUiState(),
        )

        assertTrue(recorder.updates.isEmpty())
    }

    @Test
    fun `binder saves normalized activation window range`() {
        val recorder = RecordingSettingsMutations()
        val binder = AdvancedSettingsBinder(recorder::updateSetting)

        binder.onSaveActivationRange(
            dimension = ActivationWindowDimension.Round,
            start = 10L,
            end = 5L,
            uiState = SettingsUiState(),
        )

        val update = recorder.singleUpdate()
        assertEquals("groupActivationFilter.round", update.key)
        assertTrue(update.settings.hasGroupActivationFilter())
        assertEquals(5L, update.settings.groupActivationFilter.round.start)
        assertEquals(10L, update.settings.groupActivationFilter.round.end)
    }

    private class RecordingSettingsMutations {
        data class RecordedUpdate(
            val key: String,
            val value: String,
            val settings: AppSettings,
        )

        val updates = mutableListOf<RecordedUpdate>()

        fun updateSetting(
            key: String,
            value: String,
            transform: SettingsMutation,
        ) {
            val settings =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .apply(transform)
                    .build()
            updates += RecordedUpdate(key = key, value = value, settings = settings)
        }

        fun singleUpdate(): RecordedUpdate {
            assertEquals(1, updates.size)
            return updates.single()
        }
    }

    private fun multidisorderUiState(): SettingsUiState =
        SettingsUiState(
            desync =
                DesyncCoreUiState(
                    desyncMethod = TcpChainStepKind.MultiDisorder.wireName,
                    tcpChainSteps =
                        persistentListOf(
                            TcpChainStepModel(TcpChainStepKind.TlsRec, "extlen"),
                            TcpChainStepModel(TcpChainStepKind.MultiDisorder, "sniext"),
                            TcpChainStepModel(TcpChainStepKind.MultiDisorder, "host"),
                        ),
                    chainSummary = "tcp: tlsrec(extlen) -> multidisorder(sniext) -> multidisorder(host)",
                    splitMarker = "host",
                ),
        )
}
