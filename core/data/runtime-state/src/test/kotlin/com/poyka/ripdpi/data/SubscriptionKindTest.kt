package com.poyka.ripdpi.data

import com.poyka.ripdpi.data.status.SubscriptionLifecycleState
import com.poyka.ripdpi.serialization.RipDpiJson
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Red-then-green TDD coverage for the [Subscription] entity gaining a
 * [SubscriptionKind] discriminator and a `consumedAt` timestamp, per the
 * bootstrap one-time-token import flow. A long-lived subscription is
 * refetchable; a bootstrap subscription is single-use and, once consumed,
 * carries a `consumedAt` stamp and is never re-fetched.
 */
class SubscriptionKindTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `subscription kind defaults to long-lived and consumedAt defaults to null`() {
        val subscription = Subscription(link = "https://example.com/sub")

        assertEquals(SubscriptionKind.LONG_LIVED, subscription.kind)
        assertNull(subscription.consumedAt)
    }

    @Test
    fun `a long-lived subscription round-trips through json`() {
        val group =
            ProxyGroup(
                id = "sub-ll",
                name = "Fleet",
                type = ProxyGroupType.SUBSCRIPTION,
                order = 0,
                isSelector = false,
                subscription =
                    Subscription(
                        link = "https://example.com/sub/hash",
                        kind = SubscriptionKind.LONG_LIVED,
                        consumedAt = null,
                    ),
            )

        val decoded =
            json.decodeFromString(
                ProxyGroup.serializer(),
                json.encodeToString(ProxyGroup.serializer(), group),
            )

        assertEquals(group, decoded)
        assertEquals(SubscriptionKind.LONG_LIVED, decoded.subscription?.kind)
        assertNull(decoded.subscription?.consumedAt)
    }

    @Test
    fun `a consumed bootstrap subscription round-trips through json`() {
        val group =
            ProxyGroup(
                id = "sub-boot",
                name = "First boot",
                type = ProxyGroupType.SUBSCRIPTION,
                order = 1,
                isSelector = false,
                subscription =
                    Subscription(
                        // The raw URL is discarded post-consume; only the hash is kept.
                        link = "",
                        token = "",
                        kind = SubscriptionKind.BOOTSTRAP,
                        consumedAt = 1_715_000_000_000L,
                    ),
            )

        val decoded =
            json.decodeFromString(
                ProxyGroup.serializer(),
                json.encodeToString(ProxyGroup.serializer(), group),
            )

        assertEquals(group, decoded)
        assertEquals(SubscriptionKind.BOOTSTRAP, decoded.subscription?.kind)
        assertEquals(1_715_000_000_000L, decoded.subscription?.consumedAt)
    }

    @Test
    fun `legacy payload without a kind field decodes as long-lived`() {
        // A subscription persisted before the kind field existed.
        val legacy = """{"link":"https://example.com/sub","token":"t"}"""

        val decoded = json.decodeFromString(Subscription.serializer(), legacy)

        assertEquals(SubscriptionKind.LONG_LIVED, decoded.kind)
        assertNull(decoded.consumedAt)
    }

    @Test
    fun `a bootstrap subscription reports consumed state`() {
        val unconsumed = Subscription(kind = SubscriptionKind.BOOTSTRAP, consumedAt = null)
        val consumed = Subscription(kind = SubscriptionKind.BOOTSTRAP, consumedAt = 1L)

        assertTrue(!unconsumed.isConsumed)
        assertTrue(consumed.isConsumed)
    }
}

class SubscriptionLifecycleTest {
    @Test
    fun `legacy serialized subscription defaults lifecycle metadata`() {
        val decoded =
            RipDpiJson.decodeFromString(
                Subscription.serializer(),
                """{"link":"https://example.test/sub"}""",
            )

        assertEquals(SubscriptionLifecycleState.UNKNOWN, decoded.lifecycleState)
        assertEquals(0L, decoded.lastRefreshAttemptAtEpochMillis)
        assertNull(decoded.lastRefreshFailure)
    }

    @Test
    fun `lifecycle and typed failure round trip`() {
        val expected =
            Subscription(
                lifecycleState = SubscriptionLifecycleState.UNAVAILABLE,
                lastRefreshAttemptAtEpochMillis = 42L,
                lastRefreshFailure = SubscriptionRefreshFailure.UNAVAILABLE,
            )

        val decoded =
            RipDpiJson.decodeFromString(
                Subscription.serializer(),
                RipDpiJson.encodeToString(Subscription.serializer(), expected),
            )

        assertEquals(expected, decoded)
    }

    @Test
    fun `cached unix-second expiry is immediately actionable`() {
        val subscription = Subscription(expiryDate = 1_700_000_000L)

        assertEquals(
            SubscriptionClientSignal.EXPIRED,
            subscription.clientSignalAt(nowEpochMillis = 1_700_000_000_000L),
        )
    }

    @Test
    fun `first failed attempt without a successful refresh is stale`() {
        val subscription =
            Subscription(
                lastRefreshAttemptAtEpochMillis = 1_000L,
                lastRefreshFailure = SubscriptionRefreshFailure.NETWORK_ERROR,
            )

        assertEquals(SubscriptionClientSignal.STALE, subscription.clientSignalAt(nowEpochMillis = 1_000L))
    }

    @Test
    fun `transient failure becomes stale at two effective refresh intervals`() {
        val subscription =
            Subscription(
                autoUpdateDelay = 60L,
                lastUpdated = 1_000L,
                lastRefreshAttemptAtEpochMillis = 2_000L,
                lastRefreshFailure = SubscriptionRefreshFailure.SERVER_ERROR,
            )
        val threshold = 1_000L + 2L * 60L * 60_000L

        assertNull(subscription.clientSignalAt(nowEpochMillis = threshold - 1L))
        assertEquals(SubscriptionClientSignal.STALE, subscription.clientSignalAt(nowEpochMillis = threshold))
    }

    @Test
    fun `terminal failures preserve deterministic severity order`() {
        val groups =
            listOf(
                group(
                    "stale",
                    Subscription(
                        lastRefreshAttemptAtEpochMillis = 1L,
                        lastRefreshFailure = SubscriptionRefreshFailure.NETWORK_ERROR,
                    ),
                ),
                group("unavailable", Subscription(lifecycleState = SubscriptionLifecycleState.UNAVAILABLE)),
                group(
                    "revoked",
                    Subscription(
                        lifecycleState = SubscriptionLifecycleState.SUSPENDED,
                        lastRefreshFailure = SubscriptionRefreshFailure.REVOKED,
                    ),
                ),
            )

        assertEquals(
            listOf(
                SubscriptionClientSignal.REVOKED,
                SubscriptionClientSignal.UNAVAILABLE,
                SubscriptionClientSignal.STALE,
            ),
            actionableSubscriptionSignals(groups, nowEpochMillis = 1L).map { it.second },
        )
    }

    private fun group(
        id: String,
        subscription: Subscription,
    ): ProxyGroup =
        ProxyGroup(
            id = id,
            name = id,
            type = ProxyGroupType.SUBSCRIPTION,
            order = 0,
            isSelector = false,
            subscription = subscription,
        )
}
