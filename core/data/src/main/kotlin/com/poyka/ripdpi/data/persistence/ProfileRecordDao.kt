package com.poyka.ripdpi.data.persistence

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.poyka.ripdpi.data.awg.AwgProfileEntity
import kotlinx.coroutines.flow.Flow
import java.io.ByteArrayOutputStream

class AwgProfileWithCredential(
    @Embedded val profile: AwgProfileEntity,
    val payload: ByteArray?,
)

private const val AwgProfileQuery =
    "SELECT p.*, r.payload FROM awg_profiles p LEFT JOIN profile_records r " +
        "ON r.namespace = :namespace AND r.id = p.id ORDER BY p.updatedAt DESC"

internal const val CursorSafePayloadBytes = 512 * 1024

private const val ProfileRecordHead =
    "SELECT namespace, id, ifnull(substr(payload, 1, $CursorSafePayloadBytes), x'') AS payload FROM profile_records"

interface ProfileRecordPayloadQueries {
    @Query("$ProfileRecordHead WHERE namespace IN (:namespaces) ORDER BY namespace, id")
    fun heads(namespaces: List<String>): List<ProfileRecordEntity>

    @Query("$ProfileRecordHead WHERE namespace = :namespace AND id = :id")
    fun head(
        namespace: String,
        id: String,
    ): ProfileRecordEntity?

    @Query(
        "SELECT substr(payload, :start, $CursorSafePayloadBytes) FROM profile_records " +
            "WHERE namespace = :namespace AND id = :id",
    )
    fun payloadPart(
        namespace: String,
        id: String,
        start: Int,
    ): ByteArray
}

@Dao
interface ProfileRecordDao : ProfileRecordPayloadQueries {
    @Transaction
    @Query(AwgProfileQuery)
    suspend fun listAwgProfiles(namespace: String): List<AwgProfileWithCredential>

    @Transaction
    @Query(AwgProfileQuery)
    fun observeAwgProfiles(namespace: String): Flow<List<AwgProfileWithCredential>>

    @Transaction
    fun list(namespaces: List<String>): List<ProfileRecordEntity> = heads(namespaces).map { withWholePayload(it) }

    @Transaction
    fun get(
        namespace: String,
        id: String,
    ): ProfileRecordEntity? = head(namespace, id)?.let { withWholePayload(it) }

    @Query("SELECT id FROM profile_records WHERE namespace = :namespace ORDER BY id")
    fun keys(namespace: String): List<String>

    @Query("SELECT id FROM profile_records WHERE namespace = :namespace ORDER BY id")
    fun observeKeys(namespace: String): Flow<List<String>>

    @Upsert
    fun upsert(record: ProfileRecordEntity)

    @Query("DELETE FROM profile_records WHERE namespace = :namespace AND id = :id")
    fun delete(
        namespace: String,
        id: String,
    )

    @Query("DELETE FROM profile_records WHERE namespace = :namespace")
    fun deleteNamespace(namespace: String)

    @Query("DELETE FROM profile_records")
    fun deleteAll()
}

private fun ProfileRecordPayloadQueries.withWholePayload(head: ProfileRecordEntity): ProfileRecordEntity {
    if (head.payload.size < CursorSafePayloadBytes) return head
    val whole = ByteArrayOutputStream().apply { write(head.payload) }
    do {
        val part = payloadPart(head.namespace, head.id, whole.size() + 1)
        whole.write(part)
    } while (part.size == CursorSafePayloadBytes)
    return ProfileRecordEntity(head.namespace, head.id, whole.toByteArray())
}
