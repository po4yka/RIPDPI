package com.poyka.ripdpi.data.store

import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupType
import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.data.database.RoomProfileTest
import com.poyka.ripdpi.data.persistence.ProxyGroupRows
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LargeProxyGroupCatalogTest : RoomProfileTest() {
    @Test
    fun `groups above the Android cursor window stay readable after a restart`() =
        runTest {
            val fixture = fixture()
            fixture.initialize()
            val group =
                ProxyGroup(
                    id = "large",
                    name = "Large",
                    type = ProxyGroupType.SUBSCRIPTION,
                    order = 0,
                    isSelector = false,
                    members =
                        List(2_048) { index ->
                            ProxyProfile.Vless(
                                id = "member-$index",
                                displayName = "$index".padEnd(1_500, 'x'),
                                groupId = "large",
                                server = "192.0.2.1",
                                serverPort = 443,
                                uuid = "fixture-$index",
                            )
                        },
                )
            fixture.groups.add(group)
            fixture.reopen()

            assertEquals(
                group.members,
                fixture.groups
                    .list()
                    .single()
                    .members,
            )
            val observed =
                fixture.room.profileDatabase
                    .observe(ProxyGroupRows.Namespace)
                    .first()
                    .getValue(ProxyGroupRows.Current)
            assertTrue(observed.size > 3_000_000)
        }
}
