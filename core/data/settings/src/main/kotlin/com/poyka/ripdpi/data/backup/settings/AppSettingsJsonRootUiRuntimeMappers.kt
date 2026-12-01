package com.poyka.ripdpi.data.backup.settings

import com.poyka.ripdpi.data.backup.settings.snapshot.AppSettingsSnapshot
import com.poyka.ripdpi.data.status.blocksTrafficOnEngineFailure
import com.poyka.ripdpi.data.status.setBlocksTrafficOnEngineFailure
import com.poyka.ripdpi.proto.AppSettings

internal fun AppSettingsSnapshot.withUiRuntimeSnapshot(settings: AppSettings): AppSettingsSnapshot =
    copy(
        rootUiRuntime =
            rootUiRuntime.copy(
                hapticFeedbackDisabled = settings.hapticFeedbackDisabled,
                dynamicColorEnabled = settings.dynamicColorEnabled,
                onboardingComplete = settings.onboardingComplete,
                webrtcProtectionEnabled = settings.webrtcProtectionEnabled,
                blockTrafficOnEngineFailure = settings.blocksTrafficOnEngineFailure(),
                biometricEnabled = settings.biometricEnabled,
                appIconVariant = settings.appIconVariant,
                appIconStyle = settings.appIconStyle,
            ),
    )

internal fun AppSettings.Builder.applyRootUiRuntimeSnapshot(snapshot: AppSettingsSnapshot): AppSettings.Builder =
    setAppTheme(snapshot.rootUiRuntime.appTheme)
        .setHapticFeedbackDisabled(snapshot.rootUiRuntime.hapticFeedbackDisabled)
        .setDynamicColorEnabled(snapshot.rootUiRuntime.dynamicColorEnabled)
        .setRipdpiMode(snapshot.rootUiRuntime.mode.preferenceValue)
        .setIpv6Enable(snapshot.dns.ipv6Enabled)
        .setEnableCmdSettings(snapshot.proxyDesync.enableCommandLineSettings)
        .setCmdArgs(snapshot.proxyDesync.commandLineArgs)
        .setOnboardingComplete(snapshot.rootUiRuntime.onboardingComplete)
        .setWebrtcProtectionEnabled(snapshot.rootUiRuntime.webrtcProtectionEnabled)
        .setBlocksTrafficOnEngineFailure(snapshot.rootUiRuntime.blockTrafficOnEngineFailure)
        .setBiometricEnabled(snapshot.rootUiRuntime.biometricEnabled)
        .setAppIconVariant(snapshot.rootUiRuntime.appIconVariant)
        .setAppIconStyle(snapshot.rootUiRuntime.appIconStyle)
