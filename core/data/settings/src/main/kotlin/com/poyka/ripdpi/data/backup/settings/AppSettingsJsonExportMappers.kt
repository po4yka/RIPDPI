package com.poyka.ripdpi.data.backup.settings

import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.backup.settings.snapshot.AppSettingsRootUiRuntimeSnapshot
import com.poyka.ripdpi.data.backup.settings.snapshot.AppSettingsSnapshot
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.toSettingsSections
import com.poyka.ripdpi.proto.AppSettings

internal fun AppSettings.toSnapshot(): AppSettingsSnapshot =
    AppSettingsSnapshot(
        rootUiRuntime =
            AppSettingsRootUiRuntimeSnapshot(
                appTheme = appTheme,
                mode = Mode.fromString(ripdpiMode.ifEmpty { AppSettingsSerializer.defaultValue.ripdpiMode }),
            ),
    ).withDnsSnapshot(toSettingsSections().dns, ipv6Enable)
        .withProxyDesyncSnapshot(this)
        .withQuicAdaptiveSnapshot(this)
        .withWarpSnapshot(this)
        .withRelaySnapshot(toSettingsSections().relay)
        .withRoutingSnapshot(this)
        .withChainSnapshot(this)
        .withUiRuntimeSnapshot(this)
