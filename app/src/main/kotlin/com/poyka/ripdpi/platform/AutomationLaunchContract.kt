package com.poyka.ripdpi.platform

import android.content.Intent
import com.poyka.ripdpi.platform.permissions.PermissionSnapshot
import dagger.BindsOptionalOf
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

object AutomationLaunchContract {
    const val LaunchAction = "com.poyka.ripdpi.automation.LAUNCH"
    const val LaunchUriScheme = "ripdpi-debug"
    const val LaunchUriHost = "automation"
    const val LaunchUriPath = "/launch"
    const val LaunchParamEnabled = "enabled"
    const val LaunchParamResetState = "reset_state"
    const val LaunchParamStartRoute = "start_route"
    const val LaunchParamDisableMotion = "disable_motion"
    const val LaunchParamPermissionPreset = "permission_preset"
    const val LaunchParamServicePreset = "service_preset"
    const val LaunchParamDataPreset = "data_preset"
    const val LaunchParamTheme = "theme"
    const val Enabled = "com.poyka.ripdpi.automation.ENABLED"
    const val ResetState = "com.poyka.ripdpi.automation.RESET_STATE"
    const val StartRoute = "com.poyka.ripdpi.automation.START_ROUTE"
    const val DisableMotion = "com.poyka.ripdpi.automation.DISABLE_MOTION"
    const val PermissionPreset = "com.poyka.ripdpi.automation.PERMISSION_PRESET"
    const val ServicePreset = "com.poyka.ripdpi.automation.SERVICE_PRESET"
    const val DataPreset = "com.poyka.ripdpi.automation.DATA_PRESET"
    const val Theme = "com.poyka.ripdpi.automation.THEME"
}

enum class AutomationPermissionPreset(
    val wireValue: String,
) {
    Granted("granted"),
    NotificationsMissing("notifications_missing"),
    VpnMissing("vpn_missing"),
    BatteryReview("battery_review"),
    ;

    companion object {
        fun fromWireValue(value: String?): AutomationPermissionPreset? = entries.firstOrNull { it.wireValue == value }
    }
}

enum class AutomationServicePreset(
    val wireValue: String,
) {
    Idle("idle"),
    ConnectedProxy("connected_proxy"),
    ConnectedVpn("connected_vpn"),
    Live("live"),
    ;

    companion object {
        fun fromWireValue(value: String?): AutomationServicePreset? = entries.firstOrNull { it.wireValue == value }
    }
}

enum class AutomationDataPreset(
    val wireValue: String,
) {
    CleanHome("clean_home"),
    SettingsReady("settings_ready"),
    DiagnosticsDemo("diagnostics_demo"),
    DiagnosticsReportDemo("diagnostics_report_demo"),
    BiometricLocked("biometric_locked"),
    BiometricLockedWithPin("biometric_locked_with_pin"),
    ;

    companion object {
        fun fromWireValue(value: String?): AutomationDataPreset? = entries.firstOrNull { it.wireValue == value }
    }
}

enum class AutomationThemePreset(
    val wireValue: String,
) {
    System("system"),
    Light("light"),
    Dark("dark"),
    ;

    companion object {
        fun fromWireValue(value: String?): AutomationThemePreset? = entries.firstOrNull { it.wireValue == value }
    }
}

data class AutomationLaunchConfig(
    val enabled: Boolean = false,
    val resetState: Boolean = false,
    val startRoute: String? = null,
    val disableMotion: Boolean = false,
    val permissionPreset: AutomationPermissionPreset = AutomationPermissionPreset.Granted,
    val servicePreset: AutomationServicePreset = AutomationServicePreset.Idle,
    val dataPreset: AutomationDataPreset = AutomationDataPreset.CleanHome,
    val themePreset: AutomationThemePreset = AutomationThemePreset.System,
)

interface AutomationController {
    suspend fun prepareLaunch(intent: Intent?): AutomationLaunchConfig

    fun currentLaunchConfig(): AutomationLaunchConfig = AutomationLaunchConfig()

    fun currentPermissionSnapshot(defaultSnapshot: PermissionSnapshot): PermissionSnapshot = defaultSnapshot

    fun prepareVpnPermissionIntent(defaultIntent: Intent?): Intent? = defaultIntent

    fun createAppSettingsIntent(defaultIntent: Intent): Intent = defaultIntent

    fun createBatteryOptimizationIntent(defaultIntent: Intent): Intent = defaultIntent
}

@Module
@InstallIn(SingletonComponent::class)
abstract class AutomationControllerOptionalBindingsModule {
    @BindsOptionalOf
    abstract fun bindAutomationController(): AutomationController
}
