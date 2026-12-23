package com.poyka.ripdpi.ui.screens.connection.subscription

import androidx.lifecycle.viewModelScope
import com.poyka.ripdpi.activities.FakeAppliedRuntimeConfigurationSource
import com.poyka.ripdpi.activities.runningOn
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.data.ProxyGroupType
import com.poyka.ripdpi.data.Subscription
import com.poyka.ripdpi.data.SubscriptionKind
import com.poyka.ripdpi.data.SubscriptionRefreshFailure
import com.poyka.ripdpi.data.awg.AwgActivationRequest
import com.poyka.ripdpi.data.awg.AwgSubscriptionProfile
import com.poyka.ripdpi.data.awg.testAwgProfileRepository
import com.poyka.ripdpi.data.profile.ProfileMutationPreparation
import com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt
import com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationSelection
import com.poyka.ripdpi.data.subscription.delivery.SubscriptionMirror
import com.poyka.ripdpi.data.subscription.delivery.SubscriptionMirrorSet
import com.poyka.ripdpi.subscription.SubscriptionExpiryClock
import com.poyka.ripdpi.subscription.SubscriptionOptions
import com.poyka.ripdpi.subscription.refresh.SubscriptionRefreshResult
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import com.poyka.ripdpi.testsupport.NoOpProfileMutationCoordinator
import com.poyka.ripdpi.testsupport.TestDirectAwgProfileMutationCoordinator
import com.poyka.ripdpi.ui.screens.connection.editors.awg.AwgPeerTestKey
import com.poyka.ripdpi.ui.screens.connection.editors.awg.InMemoryAwgCredentialStore
import com.poyka.ripdpi.ui.screens.connection.editors.awg.InMemoryAwgProfileDao
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class SubscriptionStatusViewModelTest {
    @get:Rule val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `repeated requests before dispatch start only one refresh and release the gate`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val requests = mutableListOf<String>()
            val gate = CompletableDeferred<Unit>()
            val viewModel =
                newViewModel { id ->
                    requests += id
                    gate.await()
                    SubscriptionRefreshResult.Updated(0)
                }
            backgroundScope.launch { viewModel.uiState.collect {} }
            runCurrent()
            viewModel.refresh("first")
            viewModel.refresh("first")
            viewModel.refresh("second")
            runCurrent()
            assertEquals(listOf("first"), requests)
            assertEquals("first", viewModel.uiState.value.refreshingGroupId)
            gate.complete(Unit)
            runCurrent()
            assertNull(viewModel.uiState.value.refreshingGroupId)
            viewModel.refresh("second")
            runCurrent()
            assertEquals(listOf("first", "second"), requests)
            assertNull(viewModel.uiState.value.refreshingGroupId)
        }

    @Test
    fun `failed refresh reports failure releases the gate and permits retry`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            var calls = 0
            val viewModel =
                newViewModel {
                    calls++
                    when (calls) {
                        1 -> throw IOException("controlled refresh failure")
                        2 -> SubscriptionRefreshResult.Failed(SubscriptionRefreshFailure.UNREACHABLE, true)
                        else -> SubscriptionRefreshResult.Updated(1)
                    }
                }
            backgroundScope.launch { viewModel.uiState.collect {} }
            runCurrent()
            repeat(2) {
                viewModel.refresh("first")
                runCurrent()
                assertNull(viewModel.uiState.value.refreshingGroupId)
                assertEquals("first", viewModel.uiState.value.refreshFailedGroupId)
            }
            viewModel.refresh("first")
            runCurrent()
            assertEquals(3, calls)
            assertNull(viewModel.uiState.value.refreshFailedGroupId)
        }

    @Test
    fun `cancellation before launch releases busy without reporting a failure`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            var calls = 0
            val viewModel =
                newViewModel {
                    calls++
                    SubscriptionRefreshResult.Updated(0)
                }
            backgroundScope.launch { viewModel.uiState.collect {} }
            runCurrent()
            val scopeJob = viewModel.viewModelScope.coroutineContext[Job]!!
            val existing = scopeJob.children.toSet()
            viewModel.refresh("first")
            scopeJob.children.first { it !in existing }.cancel()
            runCurrent()
            assertEquals(0, calls)
            assertNull(viewModel.uiState.value.refreshingGroupId)
            assertNull(viewModel.uiState.value.refreshFailedGroupId)
            viewModel.refresh("second")
            runCurrent()
            assertEquals(1, calls)
        }

    @Test
    fun `delete removes the group as a saved edit`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val groups = EmptyGroups()
            val viewModel = newViewModel(groups)
            backgroundScope.launch { viewModel.uiState.collect {} }

            viewModel.delete("first")
            runCurrent()

            assertEquals(listOf("first" to ProfileMutationOrigin.SavedEdit), groups.deletions)
            assertNull(viewModel.uiState.value.deleteFailedGroupId)
        }

    @Test
    fun `a repeated delete while one runs deletes once and disables the card`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val gate = CompletableDeferred<Unit>()
            val groups = EmptyGroups(gate = gate)
            val viewModel = newViewModel(groups)
            backgroundScope.launch { viewModel.uiState.collect {} }

            viewModel.delete("first")
            viewModel.delete("first")
            runCurrent()

            assertEquals(setOf("first"), viewModel.uiState.value.deletingGroupIds)
            gate.complete(Unit)
            runCurrent()
            assertEquals(1, groups.deletions.size)
            assertTrue(
                viewModel.uiState.value.deletingGroupIds
                    .isEmpty(),
            )
        }

    @Test
    fun `a new link drops the old source keeps the options and refreshes`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val old =
                Subscription(
                    link = "https://old.example/sub",
                    token = "old",
                    customUserAgent = "Client/1.0",
                    autoUpdate = true,
                    autoUpdateDelay = 90L,
                    subscriptionUserinfo = "upload=1; download=1; total=9",
                    tokenExpiresAtEpochMillis = 1L,
                    lastRefreshFailure = SubscriptionRefreshFailure.REVOKED,
                    mirrors =
                        SubscriptionMirrorSet(
                            listOf(SubscriptionMirror("old", "https://old-mirror.example/sub")),
                        ),
                )
            val groups =
                StoredGroups(
                    subscriptionGroup("first", "old.example", old),
                    subscriptionGroup("second", "Second", Subscription(link = "https://taken.example/sub")),
                )
            val refreshed = mutableListOf<String>()
            val viewModel =
                newViewModel(groups, refresh = {
                    refreshed += it
                    SubscriptionRefreshResult.Updated(0)
                })
            backgroundScope.launch { viewModel.uiState.collect {} }

            fun edit(link: String) {
                viewModel.editSource(checkNotNull(viewModel.uiState.value.sourceEdit).copy(link = link))
                viewModel.saveSource()
                runCurrent()
            }
            viewModel.openSource("first")
            runCurrent()
            edit("https://taken.example/sub")
            assertTrue(checkNotNull(viewModel.uiState.value.sourceEdit).linkTaken)
            assertEquals(old, groups.list().first().subscription)

            edit("https://new.example/sub")

            assertNull(viewModel.uiState.value.sourceEdit)
            assertEquals("new.example", groups.list().first().name)
            assertEquals(
                Subscription(
                    link = "https://new.example/sub",
                    customUserAgent = "Client/1.0",
                    autoUpdate = true,
                    autoUpdateDelay = 90L,
                ),
                groups.list().first().subscription,
            )
            assertEquals(listOf("first"), refreshed)
        }

    @Test
    fun `a new name keeps the source and an unusable link is not saved`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val saved = Subscription(link = "https://old.example/sub", token = "old")
            val groups = StoredGroups(subscriptionGroup("first", "old.example", saved))
            var refreshes = 0
            val viewModel =
                newViewModel(groups, refresh = {
                    refreshes++
                    SubscriptionRefreshResult.Updated(0)
                })
            backgroundScope.launch { viewModel.uiState.collect {} }
            viewModel.openSource("first")
            runCurrent()
            val edit = checkNotNull(viewModel.uiState.value.sourceEdit)

            listOf("http://plain.example/sub", "https://new.example/bootstrap/token", "").forEach { link ->
                viewModel.editSource(edit.copy(link = link))
                viewModel.saveSource()
                runCurrent()
            }
            assertEquals(saved, groups.list().single().subscription)

            viewModel.editSource(edit.copy(name = " Home "))
            viewModel.saveSource()
            runCurrent()

            assertEquals("Home", groups.list().single().name)
            assertEquals(saved, groups.list().single().subscription)
            assertEquals(0, refreshes)
        }

    @Test
    fun `a pending one-time subscription is not edited and a link edit keeps a newer name`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val pending = Subscription(link = "https://old.example/b", kind = SubscriptionKind.BOOTSTRAP)
            val groups =
                StoredGroups(
                    subscriptionGroup("pending", "Pending", pending),
                    subscriptionGroup("first", "old.example", Subscription(link = "https://old.example/sub")),
                )
            val viewModel = newViewModel(groups)
            backgroundScope.launch { viewModel.uiState.collect {} }
            viewModel.openSource("pending")
            runCurrent()
            assertNull(viewModel.uiState.value.sourceEdit)

            viewModel.openSource("first")
            runCurrent()
            groups.updateGroup("first") { it.copy(name = "Provider") }
            viewModel.editSource(
                checkNotNull(viewModel.uiState.value.sourceEdit).copy(link = "https://new.example/sub"),
            )
            viewModel.saveSource()
            viewModel.saveSource()
            runCurrent()

            assertEquals("Provider", groups.list().last().name)
            assertEquals(
                "https://new.example/sub",
                groups
                    .list()
                    .last()
                    .subscription
                    ?.link,
            )
        }

    @Test
    fun `failed options save reports the group`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val viewModel = newViewModel(saveOptions = { _, _ -> throw IOException("controlled save failure") })
            backgroundScope.launch { viewModel.uiState.collect {} }

            viewModel.saveOptions("first", SubscriptionOptions())
            runCurrent()

            assertEquals("first", viewModel.uiState.value.optionsFailedGroupId)
        }

    @Test
    fun `failed delete reports the group and a retry clears it`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val groups = EmptyGroups(deleteFailure = IOException("controlled delete failure"))
            val viewModel = newViewModel(groups)
            backgroundScope.launch { viewModel.uiState.collect {} }

            viewModel.delete("first")
            runCurrent()
            assertEquals("first", viewModel.uiState.value.deleteFailedGroupId)

            groups.deleteFailure = null
            viewModel.delete("first")
            runCurrent()
            assertNull(viewModel.uiState.value.deleteFailedGroupId)
            assertEquals(2, groups.deletions.size)
        }

    @Test
    fun `a group the running session uses directly or by its AmneziaWG profile is not deleted`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val groups = EmptyGroups()
            val viewModel = newViewModel(groups)
            val awgId = awgRepository.saveSubscriptionProfiles(listOf(awgMember("second"))).single().id
            backgroundScope.launch { viewModel.uiState.collect {} }
            applied.applications.value = runningOn(RuntimeConfigurationSelection("relay", selectorGroupId = "first"))
            runCurrent()
            assertEquals(setOf("first"), viewModel.uiState.value.inUseGroupIds)

            viewModel.delete("first")
            runCurrent()
            applied.applications.value =
                runningOn(RuntimeConfigurationSelection("relay", relayKind = "amneziawg", profileId = awgId))
            runCurrent()
            assertEquals(setOf("second"), viewModel.uiState.value.inUseGroupIds)
            viewModel.delete("second")
            runCurrent()

            assertTrue(groups.deletions.isEmpty())
            assertNotNull(awgRepository.load(awgId))
        }

    @Test
    fun `delete also removes the AmneziaWG profiles that subscription imported`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val groups = EmptyGroups()
            val viewModel = newViewModel(groups)
            val (owned, other) =
                awgRepository.saveSubscriptionProfiles(listOf(awgMember("first"), awgMember("second"))).map { it.id }

            viewModel.delete("first")
            runCurrent()

            assertEquals(listOf("first" to ProfileMutationOrigin.SavedEdit), groups.deletions)
            assertNull(awgRepository.load(owned))
            assertNotNull(awgRepository.load(other))
        }

    private val applied = FakeAppliedRuntimeConfigurationSource()
    private val awgDao = InMemoryAwgProfileDao()
    private val awgCredentials = InMemoryAwgCredentialStore()
    private val awgRepository =
        testAwgProfileRepository(
            awgDao,
            awgCredentials,
            TestDirectAwgProfileMutationCoordinator(awgDao, awgCredentials),
        )

    private fun awgMember(groupId: String) =
        AwgSubscriptionProfile(
            groupId,
            "tag:home",
            "Home",
            AwgActivationRequest(
                profileId = "",
                privateKey = "",
                peerPublicKey = AwgPeerTestKey,
                endpointHost = "$groupId.example.com",
                endpointPort = 51820,
                interfaceAddressV4 = "10.8.0.2/32",
            ),
        )

    private fun newViewModel(
        groups: ProxyGroupRepository = EmptyGroups(),
        saveOptions: suspend (String, SubscriptionOptions) -> Unit = { _, _ -> },
        refresh: suspend (String) -> SubscriptionRefreshResult = { SubscriptionRefreshResult.Updated(0) },
    ) = SubscriptionStatusViewModel(
        groups,
        object : SubscriptionExpiryClock {
            override fun nowMillis(): Long = 0

            override fun ticks(): Flow<Long> = flowOf(0)
        },
        NoOpProfileMutationCoordinator,
        awgRepository,
        applied,
        SubscriptionOptionsActions(save = saveOptions),
        refresh,
    )

    private fun subscriptionGroup(
        id: String,
        name: String,
        subscription: Subscription,
    ) = ProxyGroup(id, name, ProxyGroupType.SUBSCRIPTION, 0, isSelector = false, subscription = subscription)

    private class StoredGroups(
        vararg groups: ProxyGroup,
    ) : ProxyGroupRepository by EmptyGroups() {
        private val stored = MutableStateFlow(groups.toList())

        override suspend fun list(): List<ProxyGroup> = stored.value

        override fun groups(): Flow<List<ProxyGroup>> = stored

        override suspend fun updateGroup(
            id: String,
            transform: (ProxyGroup) -> ProxyGroup,
        ): ProxyGroup? {
            stored.value = stored.value.map { if (it.id == id) transform(it) else it }
            return stored.value.firstOrNull { it.id == id }
        }
    }

    private class EmptyGroups(
        var deleteFailure: Exception? = null,
        private val gate: CompletableDeferred<Unit>? = null,
    ) : ProxyGroupRepository {
        val deletions = mutableListOf<Pair<String, ProfileMutationOrigin>>()

        override suspend fun add(group: ProxyGroup) = Unit

        override suspend fun update(group: ProxyGroup) = Unit

        override suspend fun replaceAll(
            receipt: DurableCommandReceipt,
            groups: List<ProxyGroup>,
        ) = Unit

        override suspend fun compensateReplacement(groups: List<ProxyGroup>) = Unit

        override suspend fun delete(
            preparation: ProfileMutationPreparation,
            id: String,
        ) {
            gate?.await()
            deletions += id to preparation.origin
            deleteFailure?.let { throw it }
        }

        override suspend fun list(): List<ProxyGroup> = emptyList()

        override fun groups(): Flow<List<ProxyGroup>> = flowOf(emptyList())
    }
}
