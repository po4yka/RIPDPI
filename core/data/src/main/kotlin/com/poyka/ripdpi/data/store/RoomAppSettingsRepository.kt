package com.poyka.ripdpi.data.store

import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.database.ProfileDatabase
import com.poyka.ripdpi.data.persistence.SettingsRows
import com.poyka.ripdpi.proto.AppSettings
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class RoomAppSettingsRepository
    @Inject
    constructor(
        private val database: ProfileDatabase,
    ) : AppSettingsRepository {
        override val settings =
            database
                .observe(SettingsRows.Namespace)
                .map { SettingsRows.decode(it[SettingsRows.Current]) }
                .distinctUntilChanged()

        override suspend fun snapshot() = database.read { it.settings.snapshot() }

        override suspend fun update(transform: AppSettings.Builder.() -> Unit) =
            database.write { it.settings.update(transform) }

        override suspend fun replace(settings: AppSettings) = database.write { it.settings.replace(settings) }
    }
