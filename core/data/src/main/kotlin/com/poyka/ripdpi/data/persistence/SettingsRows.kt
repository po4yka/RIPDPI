package com.poyka.ripdpi.data.persistence

import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.decodeStoredAppSettings
import com.poyka.ripdpi.data.encodeStoredAppSettings
import com.poyka.ripdpi.proto.AppSettings

internal class SettingsRows(
    private val records: ProfileRecordAccess,
) {
    fun snapshot(): AppSettings = decode(records.read(Namespace, Current))

    fun update(transform: AppSettings.Builder.() -> Unit) = replace(snapshot().toBuilder().apply(transform).build())

    fun replace(settings: AppSettings) = records.write(Namespace, Current, encodeStoredAppSettings(settings))

    companion object {
        const val Namespace = "app_settings"
        const val Current = "current"

        fun decode(bytes: ByteArray?): AppSettings =
            bytes?.let(::decodeStoredAppSettings) ?: AppSettingsSerializer.defaultValue
    }
}
