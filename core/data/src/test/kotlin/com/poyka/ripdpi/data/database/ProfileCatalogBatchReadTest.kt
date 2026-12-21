package com.poyka.ripdpi.data.database

import app.cash.turbine.test
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupType
import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.data.profile.xray.XrayProfileMetadataRecord
import com.poyka.ripdpi.data.store.ProfileUtilityCatalogReader
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ProfileCatalogBatchReadTest : RoomProfileTest() {
    @Test
    fun `publication and multiple readers open each imported metadata row once and track later edits`() =
        runTest {
            val fixture = fixture()
            val coordinator = fixture.coordinator()
            val reader =
                ProfileUtilityCatalogReader(coordinator, fixture.stores, fixture.pauseAuthority, InlineDispatchers)
            fixture.initialize()
            val opens = AtomicInteger()
            fixture.room.beforeOpen = { namespace, _ -> if (namespace == "xray_metadata") opens.incrementAndGet() }
            for (size in listOf(100, 1_000)) {
                fixture.room.profileDatabase.write { rows ->
                    repeat(size) { index ->
                        rows.xrayMetadata.save(XrayProfileMetadataRecord("x-$index", "revision", "Name $index"))
                    }
                }
                opens.set(0)
                coordinator.recover()
                val first = reader.observe().first()
                assertEquals(size, first.entries.size)
                assertEquals(first, reader.observe().first())
                assertTrue(opens.get() in size..size + 2)
                fixture.xrayMetadata.save(XrayProfileMetadataRecord("x-0", "revision2", "New"))
                val changed = reader.observe().first()
                assertTrue(changed.entries.any { it.label == "New" })
                assertTrue(opens.get() <= size + 4)
                assertTrue(changed.generation > first.generation)
                fixture.xrayMetadata.clear("x-0")
                assertEquals(
                    size - 1,
                    reader
                        .observe()
                        .first()
                        .entries.size,
                )
                assertTrue(opens.get() <= size + 5)
            }
        }

    @Test
    fun `two active subscribers share the same committed snapshot without extra profile queries`() =
        runTest {
            val fixture = fixture()
            val coordinator = fixture.coordinator()
            val reader =
                ProfileUtilityCatalogReader(coordinator, fixture.stores, fixture.pauseAuthority, InlineDispatchers)
            reader.observe().test {
                val first = this
                assertTrue(awaitItem().entries.isEmpty())
                reader.observe().test {
                    assertTrue(awaitItem().entries.isEmpty())
                    fixture.xrayMetadata.save(XrayProfileMetadataRecord("id", "revision", "Published"))
                    val reads = AtomicInteger()
                    fixture.room.queryObserver = { sql ->
                        if (sql.startsWith("SELECT", ignoreCase = true) && "profile_records" in sql) {
                            reads.incrementAndGet()
                        }
                    }
                    coordinator.recover()
                    val snapshot = first.awaitItem()
                    assertEquals("Published", snapshot.entries.single().label)
                    assertEquals(snapshot, awaitItem())
                    assertEquals(1, reads.get())
                    cancelAndIgnoreRemainingEvents()
                }
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `failed group edit restores the committed catalog once for active readers`() =
        runTest {
            val fixture = fixture()
            val coordinator = fixture.coordinator()
            val reader =
                ProfileUtilityCatalogReader(coordinator, fixture.stores, fixture.pauseAuthority, InlineDispatchers)
            val member = ProxyProfile.Vless("member", "display", "group", "fixture.example", 443, "fixture")
            val group = ProxyGroup("group", "group", ProxyGroupType.BASIC, 0, true, members = listOf(member))
            fixture.groups.add(group)
            reader.observe().test {
                val first = this
                val original = awaitItem()
                reader.observe().test {
                    assertEquals(original, awaitItem())
                    val reads = AtomicInteger()
                    fixture.room.beforeSeal = { namespace, _ ->
                        if (namespace == "proxy_groups") {
                            fixture.room.queryObserver = { sql ->
                                if (sql.startsWith("SELECT", ignoreCase = true) && "profile_records" in sql) {
                                    reads.incrementAndGet()
                                }
                            }
                            error("Group write failed")
                        }
                    }
                    assertTrue(runCatching { fixture.groups.update(group.copy(members = emptyList())) }.isFailure)
                    val restored = first.awaitItem()
                    assertEquals(restored, awaitItem())
                    assertEquals(original.entries, restored.entries)
                    assertTrue(restored.generation > original.generation)
                    assertTrue(checkNotNull(fixture.pauseAuthority.states.value).profileUtility.catalogReady)
                    assertEquals(1, reads.get())
                    cancelAndIgnoreRemainingEvents()
                }
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `cached display data cannot bypass a lost key or a corrupted ciphertext`() =
        runTest {
            val fixture = fixture()
            val coordinator = fixture.coordinator()
            val reader =
                ProfileUtilityCatalogReader(coordinator, fixture.stores, fixture.pauseAuthority, InlineDispatchers)
            fixture.initialize()
            fixture.xrayMetadata.save(XrayProfileMetadataRecord("a", "revision"))
            fixture.xrayMetadata.save(XrayProfileMetadataRecord("b", "revision"))
            assertEquals(
                2,
                reader
                    .observe()
                    .first()
                    .entries.size,
            )
            fixture.room.beforeOpen = { _, _ -> error("Key unavailable") }
            assertTrue(runCatching { reader.observe().first() }.isFailure)
            fixture.clearFaults()
            fixture.corruptCredential("xray_metadata", "b")
            assertTrue(runCatching { reader.observe().first() }.isFailure)
        }
}
