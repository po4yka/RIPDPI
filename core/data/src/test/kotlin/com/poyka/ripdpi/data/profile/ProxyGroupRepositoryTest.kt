package com.poyka.ripdpi.data.profile

import app.cash.turbine.test
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupBlobStore
import com.poyka.ripdpi.data.ProxyGroupCatalog
import com.poyka.ripdpi.data.ProxyGroupType
import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.data.Subscription
import com.poyka.ripdpi.data.SubscriptionRefreshFailure
import com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef
import com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin
import com.poyka.ripdpi.data.subscription.singbox.PackageRoutingAction
import com.poyka.ripdpi.data.subscription.singbox.PackageRoutingRule
import com.poyka.ripdpi.data.subscription.singbox.PackageRoutingRuleOrigin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProxyGroupRepositoryTest {
    private fun newRepository(): DefaultProxyGroupRepository =
        DefaultProxyGroupRepository(
            com.poyka.ripdpi.data
                .ProxyGroupCatalog(FakeProxyGroupBlobStore()),
            com.poyka.ripdpi.data.testing
                .testMutationPreparationSource(),
        )

    private fun group(
        id: String,
        order: Int = 0,
    ) = ProxyGroup(
        id = id,
        name = "Group $id",
        type = ProxyGroupType.BASIC,
        order = order,
        isSelector = false,
    )

    @Test
    fun `add then list returns inserted groups ordered by order`() =
        runTest {
            val repository = newRepository()

            repository.add(group("b", order = 2))
            repository.add(group("a", order = 1))

            assertEquals(listOf("a", "b"), repository.list().map(ProxyGroup::id))
        }

    @Test
    fun `update replaces an existing group`() =
        runTest {
            val repository = newRepository()
            repository.add(group("g1"))

            repository.update(group("g1").copy(name = "renamed"))

            assertEquals("renamed", repository.list().single().name)
        }

    @Test
    fun `renaming a member changes only its name and keeps it in the group`() =
        runTest {
            val repository = newRepository()

            fun member(id: String) = ProxyProfile.Trojan(id, "Node $id", "g1", "$id.example.com", 443, "pw")
            repository.add(group("g1").copy(members = listOf(member("m1"), member("m2"))))

            assertTrue(repository.renameMember("m1", "Office"))
            assertEquals(false, repository.renameMember("own-server", "Office"))

            val members = repository.list().single().members
            assertEquals(listOf("m1", "m2"), members.map(ProxyProfile::id))
            assertEquals(listOf("Office", "Node m2"), members.map(ProxyProfile::displayName))
            assertEquals(member("m1").copy(displayName = "Office"), members.first())
        }

    @Test
    fun `atomic subscription update preserves concurrent group fields`() =
        runTest {
            val repository = newRepository()
            repository.add(
                group("g1").copy(
                    type = ProxyGroupType.SUBSCRIPTION,
                    subscription = Subscription(autoUpdate = true),
                ),
            )
            repository.update(
                group(
                    "g1",
                ).copy(
                    name = "renamed",
                    type = ProxyGroupType.SUBSCRIPTION,
                    subscription = Subscription(autoUpdate = true),
                ),
            )

            repository.updateSubscription("g1") {
                it.copy(lastRefreshFailure = SubscriptionRefreshFailure.NETWORK_ERROR)
            }

            val stored = repository.list().single()
            assertEquals("renamed", stored.name)
            assertEquals(SubscriptionRefreshFailure.NETWORK_ERROR, stored.subscription?.lastRefreshFailure)
        }

    @Test
    fun `delete removes a group`() =
        runTest {
            val repository = newRepository()
            repository.add(group("g1"))
            repository.add(group("g2"))

            repository.delete(
                com.poyka.ripdpi.data.profile.ProfileMutationPreparation(
                    com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitDeletion,
                    com.poyka.ripdpi.data.runtime.state
                        .PauseAuthorityRef(0),
                ),
                "g1",
            )

            assertEquals(listOf("g2"), repository.list().map(ProxyGroup::id))
            assertNull(repository.list().firstOrNull { it.id == "g1" })
        }

    @Test
    fun `package rules survive reload and disappear with their group`() =
        runTest {
            val blobStore = FakeProxyGroupBlobStore()
            val first =
                DefaultProxyGroupRepository(
                    com.poyka.ripdpi.data
                        .ProxyGroupCatalog(blobStore),
                    com.poyka.ripdpi.data.testing
                        .testMutationPreparationSource(),
                )
            val rule =
                PackageRoutingRule(
                    packageName = "com.persisted.app",
                    action = PackageRoutingAction.VIA_TUN,
                    origin = PackageRoutingRuleOrigin.Subscription("g1"),
                )
            first.add(group("g1").copy(packageRoutingRules = listOf(rule)))

            val reloaded =
                DefaultProxyGroupRepository(
                    com.poyka.ripdpi.data
                        .ProxyGroupCatalog(blobStore),
                    com.poyka.ripdpi.data.testing
                        .testMutationPreparationSource(),
                )
            assertEquals(listOf(rule), reloaded.list().single().packageRoutingRules)

            reloaded.delete(
                com.poyka.ripdpi.data.profile.ProfileMutationPreparation(
                    com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitDeletion,
                    com.poyka.ripdpi.data.runtime.state
                        .PauseAuthorityRef(0),
                ),
                "g1",
            )
            val afterDelete =
                DefaultProxyGroupRepository(
                    com.poyka.ripdpi.data
                        .ProxyGroupCatalog(blobStore),
                    com.poyka.ripdpi.data.testing
                        .testMutationPreparationSource(),
                )
            assertTrue(afterDelete.list().isEmpty())
        }

    @Test
    fun `groups flow loads validated state then emits on every change`() =
        runTest {
            val repository = newRepository()

            repository.groups().test {
                assertEquals(emptyList<ProxyGroup>(), awaitItem())

                repository.add(group("g1"))
                assertEquals(listOf("g1"), awaitItem().map(ProxyGroup::id))

                repository.update(group("g1").copy(name = "renamed"))
                assertEquals("renamed", awaitItem().single().name)

                repository.delete(
                    com.poyka.ripdpi.data.profile.ProfileMutationPreparation(
                        com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitDeletion,
                        com.poyka.ripdpi.data.runtime.state
                            .PauseAuthorityRef(0),
                    ),
                    "g1",
                )
                assertEquals(emptyList<ProxyGroup>(), awaitItem())

                cancelAndIgnoreRemainingEvents()
            }
        }
}

/** In-memory [ProxyGroupBlobStore]; AndroidKeyStore is unavailable under Robolectric. */
private class FakeProxyGroupBlobStore : ProxyGroupBlobStore {
    private val blob = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    private val mutex = kotlinx.coroutines.sync.Mutex()

    override suspend fun read(): String? = blob.value

    override suspend fun write(json: String) {
        blob.value = json
    }

    override suspend fun clear() {
        blob.value = null
    }

    override suspend fun update(transform: (String?) -> String?): String? =
        mutex.withLock { transform(blob.value).also { blob.value = it } }

    override fun observe(): kotlinx.coroutines.flow.Flow<String?> = blob
}
