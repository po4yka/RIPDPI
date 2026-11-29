package com.poyka.ripdpi.data.support

import com.poyka.ripdpi.proto.AppSettings
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

private const val SettingsPathPrefix = "settings."
private const val MaxProxyPort = 65_535

data class SupportSettingsFieldChange(
    val path: String,
    val previous: String,
    val next: String,
    val sensitivity: SupportSettingsSensitivity,
)

enum class SupportSettingsSensitivity {
    Standard,
    Sensitive,
}

sealed interface SupportSettingsFieldResult {
    data class Success(
        val change: SupportSettingsFieldChange,
    ) : SupportSettingsFieldResult

    data class Error(
        val path: String,
        val reason: SupportSettingsFieldErrorReason,
    ) : SupportSettingsFieldResult
}

enum class SupportSettingsFieldErrorReason {
    UnsupportedPath,
    UnsupportedOperation,
    InvalidValue,
}

object SupportSettingsFieldRegistry {
    private val themes = setOf("system", "light", "dark")

    private val fields =
        mapOf(
            "settings.app_theme" to
                SupportField(
                    current = { appTheme },
                    parse = { value -> value.contentOrNull?.takeIf { it in themes } },
                    write = { appTheme = it },
                    display = { theme -> theme.takeIf { it in themes || it.isEmpty() } ?: "redacted" },
                ),
            "settings.proxy_port" to
                SupportField(
                    current = { proxyPort },
                    parse = { value -> value.intOrNull?.takeIf { it in 0..MaxProxyPort } },
                    write = { proxyPort = it },
                ),
            "settings.tcp_fast_open" to
                SupportField(
                    current = { tcpFastOpen },
                    parse = JsonPrimitive::booleanOrNull,
                    write = { tcpFastOpen = it },
                ),
            "settings.proxy_allow_lan" to
                SupportField(
                    current = { proxyAllowLan },
                    parse = { value -> value.booleanOrNull?.takeIf { !it } },
                    write = { proxyAllowLan = it },
                    sensitivity = SupportSettingsSensitivity.Sensitive,
                ),
        )

    fun apply(
        builder: AppSettings.Builder,
        operation: SupportSettingsOperation,
    ): SupportSettingsFieldResult {
        if (operation.op != SupportSettingsOpSet) {
            return SupportSettingsFieldResult.Error(
                operation.path,
                SupportSettingsFieldErrorReason.UnsupportedOperation,
            )
        }
        val path =
            normalizePath(operation.path)
                ?: return SupportSettingsFieldResult.Error(
                    operation.path,
                    SupportSettingsFieldErrorReason.UnsupportedPath,
                )
        val field =
            fields[path]
                ?: return SupportSettingsFieldResult.Error(
                    operation.path,
                    SupportSettingsFieldErrorReason.UnsupportedPath,
                )
        return field.apply(builder, path, operation.value)
    }

    private fun normalizePath(path: String): String? {
        val trimmed = path.trim()
        return trimmed
            .takeIf { it.startsWith(SettingsPathPrefix) }
            ?.removePrefix(SettingsPathPrefix)
            ?.takeIf(String::isNotBlank)
            ?.let { rawName -> SettingsPathPrefix + rawName.toSnakeCase() }
    }
}

private class SupportField<T : Any>(
    private val current: AppSettings.Builder.() -> T,
    private val parse: (JsonPrimitive) -> T?,
    private val write: AppSettings.Builder.(T) -> Unit,
    private val display: (T) -> String = { it.toString() },
    private val sensitivity: SupportSettingsSensitivity = SupportSettingsSensitivity.Standard,
) {
    fun apply(
        builder: AppSettings.Builder,
        path: String,
        value: JsonElement,
    ): SupportSettingsFieldResult {
        val parsed =
            (value as? JsonPrimitive)?.let(parse)
                ?: return SupportSettingsFieldResult.Error(path, SupportSettingsFieldErrorReason.InvalidValue)
        val previous = display(builder.current())
        builder.write(parsed)
        return SupportSettingsFieldResult.Success(
            SupportSettingsFieldChange(path, previous, display(parsed), sensitivity),
        )
    }
}

private fun String.toSnakeCase(): String =
    replace(Regex("([a-z0-9])([A-Z])"), "$1_$2")
        .replace(Regex("([A-Z]+)([A-Z][a-z])"), "$1_$2")
        .replace('-', '_')
        .lowercase()
