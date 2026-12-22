package com.poyka.ripdpi.ui.screens.settings.advanced.handlers

import com.poyka.ripdpi.ui.screens.settings.options.AdvancedOptionSetting
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedTextSetting
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedToggleSetting
import com.poyka.ripdpi.ui.screens.settings.options.StrategyPackPin

internal val coreToggleHandlers: Map<AdvancedToggleSetting, CoreToggleHandler> =
    mapOf(
        AdvancedToggleSetting.UseCommandLine to
            { enabled ->
                updateBoolean("enableCmdSettings", enabled) { setEnableCmdSettings(enabled) }
            },
        AdvancedToggleSetting.DiagnosticsMonitorEnabled to
            { enabled ->
                updateBoolean("diagnosticsMonitorEnabled", enabled) {
                    setDiagnosticsMonitorEnabled(enabled)
                }
            },
        AdvancedToggleSetting.DiagnosticsExportIncludeHistory to
            { enabled ->
                updateBoolean("diagnosticsExportIncludeHistory", enabled) {
                    setDiagnosticsExportIncludeHistory(enabled)
                }
            },
        AdvancedToggleSetting.StrategyPackAllowRollbackOverride to
            { enabled ->
                updateBoolean("strategyPackAllowRollbackOverride", enabled) {
                    setStrategyPackAllowRollbackOverride(enabled)
                }
            },
        AdvancedToggleSetting.NoDomain to
            { enabled -> updateBoolean("noDomain", enabled) { setNoDomain(enabled) } },
        AdvancedToggleSetting.TcpFastOpen to
            { enabled -> updateBoolean("tcpFastOpen", enabled) { setTcpFastOpen(enabled) } },
        AdvancedToggleSetting.MixedInbound to
            { enabled -> updateBoolean("mixedInboundEnabled", enabled) { setMixedInboundEnabled(enabled) } },
        AdvancedToggleSetting.UdpAssociate to
            { enabled -> updateBoolean("udpAssociateEnabled", enabled) { setUdpAssociateEnabled(enabled) } },
        AdvancedToggleSetting.PcapCaptureEnabled to
            { enabled -> updateBoolean("pcapCaptureEnabled", enabled) { setPcapCaptureEnabled(enabled) } },
        AdvancedToggleSetting.WsTunnelAllowInsecureSni to
            { enabled ->
                updateBoolean("wsTunnelAllowInsecureSni", enabled) {
                    setWsTunnelAllowInsecureSni(enabled)
                    if (!enabled) setWsTunnelFakeSni("")
                }
            },
        AdvancedToggleSetting.ProxyAllowLan to
            { enabled ->
                updateBoolean("proxyAllowLan", enabled) { setProxyAllowLan(enabled) }
            },
        AdvancedToggleSetting.AppendHttpProxy to
            { enabled ->
                updateBoolean("appendHttpProxy", enabled) { setAppendHttpProxy(enabled) }
            },
    )

internal val coreTextHandlers: Map<AdvancedTextSetting, CoreTextHandler> =
    mapOf(
        AdvancedTextSetting.DiagnosticsSampleIntervalSeconds to
            { value, _ ->
                updateIntValue("diagnosticsSampleIntervalSeconds", value) { intervalSeconds ->
                    { setDiagnosticsSampleIntervalSeconds(intervalSeconds) }
                }
            },
        AdvancedTextSetting.DiagnosticsHistoryRetentionDays to
            { value, _ ->
                updateIntValue("diagnosticsHistoryRetentionDays", value) { retentionDays ->
                    { setDiagnosticsHistoryRetentionDays(retentionDays) }
                }
            },
        AdvancedTextSetting.CommandLineArgs to { value, _ -> updateValue("cmdArgs", value) { setCmdArgs(value) } },
        AdvancedTextSetting.ProxyIp to { value, _ -> updateValue("proxyIp", value) { setProxyIp(value) } },
        AdvancedTextSetting.ProxyPort to
            { value, _ -> updateIntValue("proxyPort", value) { port -> { setProxyPort(port) } } },
        AdvancedTextSetting.MaxConnections to
            { value, _ ->
                updateIntValue("maxConnections", value) { maxConnections ->
                    { setMaxConnections(maxConnections) }
                }
            },
        AdvancedTextSetting.BufferSize to
            { value, _ -> updateIntValue("bufferSize", value) { bufferSize -> { setBufferSize(bufferSize) } } },
        AdvancedTextSetting.HostsBlacklist to
            { value, _ -> updateValue("hostsBlacklist", value) { setHostsBlacklist(value) } },
        AdvancedTextSetting.HostsWhitelist to
            { value, _ -> updateValue("hostsWhitelist", value) { setHostsWhitelist(value) } },
    )

internal val coreOptionHandlers: Map<AdvancedOptionSetting, CoreOptionHandler> =
    mapOf(
        AdvancedOptionSetting.HostsMode to
            { value, _ -> updateValue("hostsMode", value) { setHostsMode(value) } },
        AdvancedOptionSetting.StrategyPackRefreshPolicy to
            { value, _ -> updateValue("strategyPackRefreshPolicy", value) { setStrategyPackRefreshPolicy(value) } },
        AdvancedOptionSetting.StrategyPackChannel to
            { value, _ -> updateValue("strategyPackChannel", value) { setStrategyPackChannel(value) } },
        AdvancedOptionSetting.StrategyPackPin to
            { value, _ ->
                val pin = StrategyPackPin.decode(value)
                updateValue("strategyPackPinnedVersion", value) {
                    setStrategyPackPinnedId(pin.id)
                    setStrategyPackPinnedVersion(pin.version)
                }
            },
    )
