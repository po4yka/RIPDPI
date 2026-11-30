package com.poyka.ripdpi.service.relay.model

import com.poyka.ripdpi.core.RipDpiRelayRuntime

internal const val RelayKindGoogleAppsScript = "google_apps_script"

internal interface GoogleAppsScriptRelayRuntimeFactory {
    fun create(): RipDpiRelayRuntime
}
