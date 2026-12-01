package com.poyka.ripdpi.data.store

import com.poyka.ripdpi.data.ProxyGroupBlobStore
import com.poyka.ripdpi.data.database.ProfileDatabase
import com.poyka.ripdpi.data.persistence.ProxyGroupRows
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class RoomProxyGroupBlobStore
    @Inject
    constructor(
        private val database: ProfileDatabase,
    ) : ProxyGroupBlobStore {
        override suspend fun read() = database.read { it.groups.read() }

        override suspend fun write(json: String) = database.write { it.groups.write(json) }

        override suspend fun clear() = database.write { it.groups.clear() }

        override suspend fun update(transform: (String?) -> String?): String? =
            database.write { rows ->
                transform(rows.groups.read()).also { if (it == null) rows.groups.clear() else rows.groups.write(it) }
            }

        override fun observe() =
            database
                .observe(ProxyGroupRows.Namespace)
                .map { it[ProxyGroupRows.Current]?.decodeToString() }
                .distinctUntilChanged()
    }
