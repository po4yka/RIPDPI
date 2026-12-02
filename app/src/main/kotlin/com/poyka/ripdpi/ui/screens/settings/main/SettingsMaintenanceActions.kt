package com.poyka.ripdpi.ui.screens.settings.main

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.HostPackPreset
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.applyCuratedHostPack
import com.poyka.ripdpi.data.runtime.evidence.StrategyPackStateStore
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.strategy.ActivationFilterModel
import com.poyka.ripdpi.data.strategy.DefaultAdaptiveFakeTtlDelta
import com.poyka.ripdpi.data.strategy.DefaultAdaptiveFakeTtlFallback
import com.poyka.ripdpi.data.strategy.DefaultAdaptiveFakeTtlMax
import com.poyka.ripdpi.data.strategy.DefaultAdaptiveFakeTtlMin
import com.poyka.ripdpi.data.strategy.DefaultFakeSni
import com.poyka.ripdpi.data.strategy.FakePayloadProfileCompatDefault
import com.poyka.ripdpi.data.strategy.FakeTlsSniModeFixed
import com.poyka.ripdpi.data.strategy.setGroupActivationFilterCompat
import com.poyka.ripdpi.diagnostics.DiagnosticsRememberedPolicySource
import com.poyka.ripdpi.service.telemetry.snapshot.TelemetryInstallSaltStore
import com.poyka.ripdpi.strategy.StrategyPackService
import com.poyka.ripdpi.ui.feature.connection.runtime.message
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.feature.settings.hosts.HostPackCatalogRefreshResult
import com.poyka.ripdpi.ui.feature.settings.hosts.HostPackCatalogUiStateCoordinator
import com.poyka.ripdpi.ui.feature.settings.hosts.HostPackCatalogUiStateStore
import com.poyka.ripdpi.ui.feature.settings.hosts.HostPackRefreshFailureCodeUiModel
import com.poyka.ripdpi.ui.feature.settings.hosts.LearnedHostsEraseResult
import com.poyka.ripdpi.ui.feature.settings.hosts.LearnedHostsEraser
import com.poyka.ripdpi.ui.feature.settings.hosts.StrategyPackCatalogUiState
import com.poyka.ripdpi.ui.screens.settings.options.defaultValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal class SettingsMaintenanceActions(
    private val learnedHostsEraser: LearnedHostsEraser,
    private val rememberedPolicySource: DiagnosticsRememberedPolicySource,
    private val strategyPackService: StrategyPackService,
    private val strategyPackStateStore: StrategyPackStateStore,
    private val hostPackCatalogUiStateCoordinator: HostPackCatalogUiStateCoordinator,
    private val hostPackCatalogUiStateStore: HostPackCatalogUiStateStore,
    private val telemetrySaltStore: TelemetryInstallSaltStore,
    private val mutations: SettingsMutationRunner,
    private val hostAutolearnStoreRefresh: MutableStateFlow<Int>,
    private val strategyPackCatalogState: MutableStateFlow<StrategyPackCatalogUiState>,
    private val currentUiState: () -> SettingsUiState,
    private val currentServiceStatus: () -> AppStatus,
) {
    fun loadInitialHostPackCatalog() {
        mutations.launch {
            hostPackCatalogUiStateCoordinator.ensureLoaded()
        }
    }

    fun loadInitialStrategyPackCatalog() {
        strategyPackCatalogState.value =
            StrategyPackCatalogUiState(
                runtimeState = strategyPackStateStore.state.value,
            )
    }

    fun resetSettings() {
        mutations.launch {
            replace(
                settings = AppSettingsSerializer.defaultValue,
                effect = SettingsEffect.SettingChanged(key = "settings", value = "reset"),
            )
        }
    }

    fun applyHostPackPreset(
        preset: HostPackPreset,
        targetMode: String,
        applyMode: String,
    ) {
        mutations.launch {
            updateDirect {
                val result =
                    applyCuratedHostPack(
                        currentBlacklist = hostsBlacklist,
                        currentWhitelist = hostsWhitelist,
                        presetHosts = preset.hosts,
                        targetMode = targetMode,
                        applyMode = applyMode,
                    )
                setHostsMode(result.hostsMode)
                setHostsBlacklist(result.hostsBlacklist)
                setHostsWhitelist(result.hostsWhitelist)
            }
            emit(SettingsEffect.SettingChanged(key = "hostPackPreset", value = preset.id))
        }
    }

    fun refreshHostPackCatalog() {
        mutations.launch {
            val effect =
                when (hostPackCatalogUiStateCoordinator.refresh()) {
                    is HostPackCatalogRefreshResult.Success -> {
                        SettingsEffect.Notice(
                            title = R.string.notice_host_packs_refreshed_title,
                            message = R.string.notice_host_packs_refreshed_message,
                            tone = SettingsNoticeTone.Info,
                        )
                    }

                    is HostPackCatalogRefreshResult.Failure -> {
                        when (hostPackCatalogUiStateStore.state.value.lastRefreshFailureCode) {
                            HostPackRefreshFailureCodeUiModel.VerificationFailed -> {
                                SettingsEffect.Notice(
                                    title =
                                        R.string.notice_host_pack_verification_failed_title,
                                    message =
                                        R.string.notice_host_pack_verification_failed_message,
                                    tone = SettingsNoticeTone.Error,
                                )
                            }

                            HostPackRefreshFailureCodeUiModel.InvalidSnapshot -> {
                                SettingsEffect.Notice(
                                    title = R.string.notice_host_pack_refresh_failed_title,
                                    message =
                                        R.string.notice_host_pack_refresh_failed_message,
                                    tone = SettingsNoticeTone.Error,
                                )
                            }

                            HostPackRefreshFailureCodeUiModel.DownloadFailed,
                            null,
                            -> {
                                SettingsEffect.Notice(
                                    title = R.string.notice_host_pack_download_failed_title,
                                    message =
                                        R.string.notice_host_pack_download_failed_message,
                                    tone = SettingsNoticeTone.Warning,
                                )
                            }
                        }
                    }
                }
            emit(effect)
        }
    }

    fun refreshStrategyPackCatalog() {
        strategyPackCatalogState.update { current ->
            current.copy(isRefreshing = true)
        }
        mutations.launch {
            runCatching {
                strategyPackService.refreshNow()
            }.onFailure { error ->
                Logger.w(error, tag = LogTags.UI) { "Strategy-pack catalog refresh failed" }
                strategyPackCatalogState.value =
                    StrategyPackCatalogUiState(
                        runtimeState = strategyPackStateStore.state.value,
                        isRefreshing = false,
                    )
                emit(
                    SettingsEffect.Notice(
                        title = R.string.notice_strategy_pack_refresh_failed_title,
                        message = R.string.notice_strategy_pack_refresh_failed_message,
                        tone = SettingsNoticeTone.Warning,
                    ),
                )
                return@launch
            }
            strategyPackCatalogState.value =
                StrategyPackCatalogUiState(
                    runtimeState = strategyPackStateStore.state.value,
                    isRefreshing = false,
                )
            emit(
                SettingsEffect.Notice(
                    title = R.string.notice_strategy_packs_refreshed_title,
                    message = R.string.notice_strategy_packs_refreshed_message,
                    tone = SettingsNoticeTone.Info,
                ),
            )
        }
    }

    fun forgetLearnedHosts() {
        mutations.launch {
            val result = learnedHostsEraser.erase()
            hostAutolearnStoreRefresh.update { it + 1 }
            val effect =
                when (result) {
                    LearnedHostsEraseResult.Failed -> {
                        SettingsEffect.Notice(
                            title = R.string.notice_learned_hosts_clear_failed_title,
                            message = R.string.notice_learned_hosts_clear_failed_message,
                            tone = SettingsNoticeTone.Error,
                        )
                    }

                    LearnedHostsEraseResult.ClearedAfterStop -> {
                        SettingsEffect.Notice(
                            title = R.string.notice_learned_hosts_cleared_next_start_title,
                            message =
                                R.string.notice_learned_hosts_cleared_next_start_message,
                            tone = SettingsNoticeTone.Info,
                        )
                    }

                    LearnedHostsEraseResult.Cleared -> {
                        SettingsEffect.Notice(
                            title = R.string.notice_learned_hosts_cleared_title,
                            message = R.string.notice_learned_hosts_cleared_message,
                            tone = SettingsNoticeTone.Info,
                        )
                    }
                }
            emit(effect)
        }
    }

    fun clearRememberedNetworks() {
        mutations.launch {
            rememberedPolicySource.clearAll()
            emit(
                SettingsEffect.Notice(
                    title = R.string.notice_remembered_networks_cleared_title,
                    message = R.string.notice_remembered_networks_cleared_message,
                    tone = SettingsNoticeTone.Info,
                ),
            )
        }
    }

    fun setFieldReportEnabled(enabled: Boolean) {
        mutations.updateSetting(key = "fieldReportEnabled", value = enabled.toString()) {
            setFieldReportEnabled(enabled)
        }
    }

    fun rotateTelemetrySalt() {
        mutations.launch {
            telemetrySaltStore.rotateSalt()
            emit(
                SettingsEffect.Notice(
                    title = R.string.notice_telemetry_salt_reset_title,
                    message = R.string.notice_telemetry_salt_reset_message,
                    tone = SettingsNoticeTone.Info,
                ),
            )
        }
    }

    fun resetFakeTlsProfile() {
        mutations.launch {
            updateDirect {
                setFakeTlsUseOriginal(false)
                setFakeTlsRandomize(false)
                setFakeTlsDupSessionId(false)
                setFakeTlsPadEncap(false)
                setFakeTlsSize(0)
                setFakeTlsSniMode(FakeTlsSniModeFixed)
                setFakeSni(DefaultFakeSni)
            }
            emit(
                if (currentServiceStatus() == AppStatus.Running) {
                    SettingsEffect.Notice(
                        title = R.string.notice_fake_tls_reset_next_start_title,
                        message = R.string.notice_fake_tls_reset_next_start_message,
                        tone = SettingsNoticeTone.Info,
                    )
                } else {
                    SettingsEffect.Notice(
                        title = R.string.notice_fake_tls_reset_title,
                        message = R.string.notice_fake_tls_reset_message,
                        tone = SettingsNoticeTone.Info,
                    )
                },
            )
        }
    }

    fun resetAdaptiveFakeTtlProfile() {
        mutations.launch {
            val currentState = currentUiState()
            updateDirect {
                setAdaptiveFakeTtlEnabled(false)
                setAdaptiveFakeTtlDelta(DefaultAdaptiveFakeTtlDelta)
                setAdaptiveFakeTtlMin(DefaultAdaptiveFakeTtlMin)
                setAdaptiveFakeTtlMax(DefaultAdaptiveFakeTtlMax)
                setAdaptiveFakeTtlFallback(
                    currentState.fake.fakeTtl.takeIf { it > 0 } ?: DefaultAdaptiveFakeTtlFallback,
                )
            }
            emit(
                if (currentServiceStatus() == AppStatus.Running) {
                    SettingsEffect.Notice(
                        title = R.string.notice_adaptive_ttl_reset_next_start_title,
                        message = R.string.notice_adaptive_ttl_reset_next_start_message,
                        tone = SettingsNoticeTone.Info,
                    )
                } else {
                    SettingsEffect.Notice(
                        title = R.string.notice_adaptive_ttl_reset_title,
                        message = R.string.notice_adaptive_ttl_reset_message,
                        tone = SettingsNoticeTone.Info,
                    )
                },
            )
        }
    }

    fun resetFakePayloadLibrary() {
        mutations.launch {
            updateDirect {
                setHttpFakeProfile(FakePayloadProfileCompatDefault)
                setTlsFakeProfile(FakePayloadProfileCompatDefault)
                setFakeTlsSecondaryProfile("")
                setUdpFakeProfile(FakePayloadProfileCompatDefault)
            }
            emit(
                if (currentServiceStatus() == AppStatus.Running) {
                    SettingsEffect.Notice(
                        title = R.string.notice_fake_payload_reset_next_start_title,
                        message = R.string.notice_fake_payload_reset_next_start_message,
                        tone = SettingsNoticeTone.Info,
                    )
                } else {
                    SettingsEffect.Notice(
                        title = R.string.notice_fake_payload_reset_title,
                        message = R.string.notice_fake_payload_reset_message,
                        tone = SettingsNoticeTone.Info,
                    )
                },
            )
        }
    }

    fun resetHttpParserEvasions() {
        mutations.launch {
            updateDirect {
                setHostMixedCase(false)
                setDomainMixedCase(false)
                setHostRemoveSpaces(false)
                setHttpHostPad(false)
                setHttpMethodEol(false)
                setHttpUnixEol(false)
                setHttpMethodSpace(false)
                setHttpHostExtraSpace(false)
                setHttpHostTab(false)
            }
            emit(
                if (currentServiceStatus() == AppStatus.Running) {
                    SettingsEffect.Notice(
                        title = R.string.notice_http_parser_reset_next_start_title,
                        message = R.string.notice_http_parser_reset_next_start_message,
                        tone = SettingsNoticeTone.Info,
                    )
                } else {
                    SettingsEffect.Notice(
                        title = R.string.notice_http_parser_reset_title,
                        message = R.string.notice_http_parser_reset_message,
                        tone = SettingsNoticeTone.Info,
                    )
                },
            )
        }
    }

    fun resetActivationWindow() {
        mutations.launch {
            updateDirect {
                setGroupActivationFilterCompat(ActivationFilterModel())
            }
            emit(
                if (currentServiceStatus() == AppStatus.Running) {
                    SettingsEffect.Notice(
                        title = R.string.notice_activation_window_reset_next_start_title,
                        message = R.string.notice_activation_window_reset_next_start_message,
                        tone = SettingsNoticeTone.Info,
                    )
                } else {
                    SettingsEffect.Notice(
                        title = R.string.notice_activation_window_reset_title,
                        message = R.string.notice_activation_window_reset_message,
                        tone = SettingsNoticeTone.Info,
                    )
                },
            )
        }
    }
}
