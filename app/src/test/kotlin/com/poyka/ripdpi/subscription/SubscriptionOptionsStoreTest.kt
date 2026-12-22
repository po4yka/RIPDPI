package com.poyka.ripdpi.subscription

import com.poyka.ripdpi.activities.TestEmptyProxyGroupRepository
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupType
import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.data.SelectorFailover
import com.poyka.ripdpi.data.Subscription
import com.poyka.ripdpi.subscription.refresh.SubscriptionRefreshTestSupport
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment

class SubscriptionOptionsStoreTest : SubscriptionRefreshTestSupport() {
    private val declared =
        """{"outbounds":[
        {"type":"selector","tag":"select","outbounds":["a","b","auto"],"default":"a"},
        {"type":"urltest","tag":"auto","url":"https://declared.example/204","interval":"60s","tolerance":70},
        {"type":"trojan","tls":{"enabled":true},"tag":"a","server":"a.example","server_port":443,"password":"fixture"},
        {"type":"trojan","tls":{"enabled":true},"tag":"b","server":"b.example","server_port":443,"password":"fixture"}
        ]}"""
    private val userCheck = SubscriptionCheckOptions("https://user.example/204", 30, 120)

    @Test
    fun `a refresh keeps every option the user set and a reset brings back the declared check`() =
        runTest {
            val fixture =
                fixture(
                    now = 3_000L,
                    withUserCheck = { current, refreshed -> checks().withUserCheck(current, refreshed) },
                )
            val store = SubscriptionOptionsStore(RuntimeEnvironment.getApplication(), fixture.repository)

            suspend fun options() = store.optionsOf(fixture.repository.list().single())

            server.enqueue(response(200, declared))
            fixture.coordinator.refresh("subscription-group")
            assertEquals(SubscriptionCheckOptions("https://declared.example/204", 60, 70), options().check)
            assertFalse(options().checkSetByUser)

            val update = SubscriptionUpdateOptions(automatic = false, intervalMinutes = 90, userAgent = "Client/1.0")
            store.save("subscription-group", SubscriptionOptions(update, userCheck))
            assertEquals(SubscriptionOptions(update, userCheck, checkSetByUser = true), options())

            server.enqueue(response(200, declared.replace("60s", "90s")))
            fixture.coordinator.refresh("subscription-group")
            assertEquals(SubscriptionOptions(update, userCheck, checkSetByUser = true), options())
            server.takeRequest()
            assertEquals("Client/1.0", server.takeRequest().headers["User-Agent"])

            store.useDeclaredCheck("subscription-group")
            val declaredCheck = SubscriptionCheckOptions("https://declared.example/204", 90, 70)
            assertEquals(SubscriptionOptions(update, declaredCheck), options())
        }

    @Test
    fun `a check that a backup replaced is not overwritten by the older user check`() =
        runTest {
            val fixture =
                fixture(
                    now = 3_000L,
                    withUserCheck = { current, refreshed -> checks().withUserCheck(current, refreshed) },
                )
            val store = SubscriptionOptionsStore(RuntimeEnvironment.getApplication(), fixture.repository)
            server.enqueue(response(200, declared))
            fixture.coordinator.refresh("subscription-group")
            val backup = fixture.repository.list().single()
            store.save("subscription-group", store.optionsOf(backup).copy(check = userCheck))

            assertFalse(store.optionsOf(backup).checkSetByUser)
            assertEquals(backup, store.withUserCheck(backup, backup))
        }

    @Test
    fun `saving only update options does not claim the declared check`() =
        runTest {
            val fixture = fixture(now = 3_000L)
            val store = SubscriptionOptionsStore(RuntimeEnvironment.getApplication(), fixture.repository)
            server.enqueue(response(200, declared))
            fixture.coordinator.refresh("subscription-group")
            val options = store.optionsOf(fixture.repository.list().single())

            store.save("subscription-group", options.copy(update = options.update?.copy(userAgent = "Client/1.0")))

            assertFalse(store.optionsOf(fixture.repository.list().single()).checkSetByUser)
        }

    @Test
    fun `a manual policy stays manual and a bundle without a link has no update options`() {
        val store = SubscriptionOptionsStore(RuntimeEnvironment.getApplication(), TestEmptyProxyGroupRepository)
        val automatic = group(SelectorFailover("https://declared.example/204", 60, 70))
        assertNull(store.withUserCheck(automatic, group(failover = null)).failover)
        assertNull(store.optionsOf(automatic).update)
        assertTrue(store.optionsOf(automatic).check != null)
        assertNull(store.optionsOf(automatic.copy(isSelector = false)).check)
    }

    private fun checks() = SubscriptionOptionsStore(RuntimeEnvironment.getApplication(), TestEmptyProxyGroupRepository)

    private fun group(failover: SelectorFailover?) =
        ProxyGroup(
            id = "g",
            name = "Group",
            type = ProxyGroupType.SUBSCRIPTION,
            order = 0,
            isSelector = true,
            subscription = Subscription(),
            members = listOf(ProxyProfile.Trojan("m", "Node", "g", "node.example", 443, "fixture")),
            failover = failover,
        )
}
