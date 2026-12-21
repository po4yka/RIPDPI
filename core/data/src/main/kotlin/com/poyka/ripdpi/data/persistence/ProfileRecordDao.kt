package com.poyka.ripdpi.data.persistence

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.poyka.ripdpi.data.awg.AwgProfileEntity
import kotlinx.coroutines.flow.Flow

class AwgProfileWithCredential(
    @Embedded val profile: AwgProfileEntity,
    val payload: ByteArray?,
)

private const val AwgProfileQuery =
    "SELECT p.*, r.payload FROM awg_profiles p LEFT JOIN profile_records r " +
        "ON r.namespace = :namespace AND r.id = p.id ORDER BY p.updatedAt DESC"

@Dao
interface ProfileRecordDao {
    @Transaction
    @Query(AwgProfileQuery)
    suspend fun listAwgProfiles(namespace: String): List<AwgProfileWithCredential>

    @Transaction
    @Query(AwgProfileQuery)
    fun observeAwgProfiles(namespace: String): Flow<List<AwgProfileWithCredential>>

    @Query("SELECT * FROM profile_records WHERE namespace IN (:namespaces) ORDER BY namespace, id")
    fun catalogRecords(namespaces: List<String>): List<ProfileRecordEntity>

    @Query("SELECT * FROM profile_records WHERE namespace = :namespace AND id = :id")
    fun get(
        namespace: String,
        id: String,
    ): ProfileRecordEntity?

    @Query("SELECT * FROM profile_records WHERE namespace = :namespace ORDER BY id")
    fun list(namespace: String): List<ProfileRecordEntity>

    @Query("SELECT id FROM profile_records WHERE namespace = :namespace ORDER BY id")
    fun keys(namespace: String): List<String>

    @Query("SELECT * FROM profile_records WHERE namespace = :namespace ORDER BY id")
    fun observeNamespace(namespace: String): Flow<List<ProfileRecordEntity>>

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
