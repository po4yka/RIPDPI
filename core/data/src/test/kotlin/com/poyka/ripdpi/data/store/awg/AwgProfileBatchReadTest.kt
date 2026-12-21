package com.poyka.ripdpi.data.store.awg

import com.poyka.ripdpi.data.awg.AwgProfileEntity
import com.poyka.ripdpi.data.awg.AwgSecrets
import com.poyka.ripdpi.data.awg.AwgStoredRecord
import com.poyka.ripdpi.data.awg.AwgSubscriptionProfile
import com.poyka.ripdpi.data.database.corruptCredential
import com.poyka.ripdpi.data.secret.UnreadableCredentialException
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class AwgProfileBatchReadTest : AwgProfileRepositoryRoomFixture() {
    @Test
    fun `listing and observing a large catalog take a bounded number of queries and isolate damaged secrets`() =
        runRoomTest {
            for (size in listOf(100, 1_000)) {
                fixture.room.profileDatabase.write { rows ->
                    repeat(size) { index ->
                        val id = "awg-$index"
                        rows.awgProfiles.upsertProfile(AwgProfileEntity(id, id, "{}", index.toLong()))
                        if (index > 0) rows.awgCredentials.save(id, AwgSecrets(privateKey = "key-$index"))
                    }
                }
                fixture.corruptCredential("awg_credentials", "awg-1")
                val store = fixture.room.awgRecords
                checkBatch(size) { store.list() }
                checkBatch(size) { store.observe().first() }
            }
        }

    @Test
    fun `a hundred subscriptions commit or roll back together`() = checkImport(100)

    @Test
    fun `a thousand subscriptions commit or roll back together`() = checkImport(1_000)

    private fun checkImport(size: Int) =
        runRoomTest {
            val profiles =
                List(size) { index ->
                    AwgSubscriptionProfile("group", "tag:$index", "Server $index", sampleRequest())
                }
            fixture.coordinator().recover()
            val before = fixture.snapshot()
            val generation = fixture.mutationGeneration.generation.value
            val writes = AtomicInteger()
            fixture.room.beforeSeal = { namespace, _ ->
                if (namespace == "awg_credentials" && writes.incrementAndGet() == size / 2) error("Key unavailable")
            }
            assertTrue(runCatching { repository.saveSubscriptionProfiles(profiles) }.isFailure)
            assertEquals(size / 2, writes.get())
            assertEquals(before, fixture.snapshot())
            assertEquals(generation, fixture.mutationGeneration.generation.value)
            fixture.clearFaults()

            val imported = repository.saveSubscriptionProfiles(profiles)
            assertEquals(profiles.map { it.name }, imported.map { it.name })
            assertEquals(size, imported.map { it.id }.distinct().size)
            assertEquals(generation + 1, fixture.mutationGeneration.generation.value)
            assertEquals(imported.map { it.id }.toSet(), dao.allProfiles().map { it.id }.toSet())
        }

    private suspend fun checkBatch(
        size: Int,
        read: suspend () -> List<AwgStoredRecord>,
    ) {
        val selects = AtomicInteger()
        fixture.room.queryObserver = { sql ->
            if (sql.startsWith("SELECT", ignoreCase = true) &&
                ("awg_profiles" in sql || "profile_records" in sql)
            ) {
                selects.incrementAndGet()
            }
        }
        val batch = read()
        fixture.room.queryObserver = null
        assertEquals(size, batch.size)
        assertEquals((size - 1 downTo 0).map { "awg-$it" }, batch.map { it.profile.id })
        assertNull(batch.last().secrets.getOrThrow())
        assertTrue(batch[size - 2].secrets.exceptionOrNull() is UnreadableCredentialException)
        assertEquals(
            "key-${size - 1}",
            batch
                .first()
                .secrets
                .getOrThrow()
                ?.privateKey,
        )
        assertTrue("Profile SELECTs: $selects", selects.get() in 1..2)
    }
}
