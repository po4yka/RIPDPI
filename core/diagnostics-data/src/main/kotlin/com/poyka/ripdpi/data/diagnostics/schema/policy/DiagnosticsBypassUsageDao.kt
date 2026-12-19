package com.poyka.ripdpi.data.diagnostics.schema.policy

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DiagnosticsBypassUsageDao {
    @Query(
        """
        SELECT * FROM bypass_usage_sessions
        WHERE (:beforeTime IS NULL OR startedAt < :beforeTime OR (startedAt = :beforeTime AND id < :beforeId))
        ORDER BY startedAt DESC, id DESC LIMIT :limit
        """,
    )
    fun observeBypassUsageSessions(
        limit: Int = 100,
        beforeTime: Long? = null,
        beforeId: String? = null,
    ): Flow<List<BypassUsageSessionEntity>>

    @Query("SELECT * FROM bypass_usage_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getBypassUsageSession(sessionId: String): BypassUsageSessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBypassUsageSession(session: BypassUsageSessionEntity)

    @Query("DELETE FROM bypass_usage_sessions")
    suspend fun deleteAllBypassUsageSessions()
}
