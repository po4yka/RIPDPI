package com.poyka.ripdpi.ui.screens.settings.routes

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.data.RelayKindNaiveProxy
import com.poyka.ripdpi.data.RelayKindTrojan
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.RelayProfileStore
import com.poyka.ripdpi.data.rules.OutboundTag
import com.poyka.ripdpi.data.rules.RuleDao
import com.poyka.ripdpi.data.rules.RuleEntity
import com.poyka.ripdpi.data.rules.RuleRepository
import com.poyka.ripdpi.data.rules.ruleTargetId
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.service.routing.app.InstalledPackagesProvider
import com.poyka.ripdpi.service.routing.destination.DestinationRoutingPolicyErrorCode
import com.poyka.ripdpi.service.routing.destination.DestinationRoutingPolicyField
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RuleEditorViewModelTest {
    @get:Rule val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `save before hydration leaves an existing rule unchanged`() =
        runTest {
            val existing = RuleEntity(id = 7L, name = "Original", domains = "old.example", ports = "443")
            val dao = FakeRuleDao(listOf(existing))
            val hydrationGate = CompletableDeferred<Unit>()
            val groups = FakeProxyGroupRepository(hydrationGate)
            val viewModel = newViewModel(ruleId = existing.id, dao = dao, groups = groups)
            groups.listStarted.await()

            viewModel.setDomains("new.example")
            viewModel.save {}
            runCurrent()

            assertEquals(existing, dao.rules.single())
            assertFalse(viewModel.uiState.value.loaded)

            hydrationGate.complete(Unit)
            viewModel.uiState.first { it.loaded }
            assertEquals(existing.domains, viewModel.uiState.value.domains)
            viewModel.setDomains("new.example")
            viewModel.save {}
            runCurrent()
            assertEquals(existing.copy(domains = "new.example"), dao.rules.single())
        }

    @Test
    fun `rule the engine rejects is not saved until it is fixed or disabled`() =
        runTest {
            val rejected =
                listOf(
                    RuleEntity(id = 3L, domains = "a.example", processName = "app"),
                    RuleEntity(id = 3L, domains = "a.example", sourcePorts = "1024"),
                    RuleEntity(id = 3L, domains = "a.example", outboundTag = OutboundTag.Group(9L)),
                    RuleEntity(id = 3L, domains = "domain_regex:^a$"),
                    RuleEntity(id = 3L, ipCidrs = "10.0.0.0/99"),
                    RuleEntity(id = 3L, ports = "70000"),
                )
            rejected.forEach { rule ->
                val dao = FakeRuleDao(listOf(rule))
                val viewModel = newViewModel(rule.id, dao)
                viewModel.uiState.first { it.loaded }
                var saves = 0
                viewModel.setName("Renamed")

                viewModel.save { saves++ }
                runCurrent()
                assertEquals(rule.toString(), rule, dao.rules.single())
                assertEquals(0, saves)

                viewModel.setEnabled(false)
                viewModel.save { saves++ }
                runCurrent()
                assertEquals(1, saves)
                assertFalse(dao.rules.single().enabled)
            }
        }

    @Test
    fun `app rule can be applied from Android 10`() {
        assertNull(RuleEntity(id = 3L, packages = setOf("com.example.app")).applyError())
    }

    @Test
    @Config(sdk = [28])
    fun `app rule names the app selection below Android 10`() {
        val error = RuleEntity(id = 3L, packages = setOf("com.example.app")).applyError()
        assertEquals(DestinationRoutingPolicyField.PACKAGES, error?.field)
    }

    @Test
    fun `picker keeps a stored app that is not installed`() {
        val installed = InstalledAppItem("com.example.here", "Here")
        val state =
            RuleEditorUiState(
                packages = persistentSetOf("com.example.gone", "com.example.here"),
                installedApps = persistentListOf(installed),
            )

        assertEquals(listOf(InstalledAppItem("com.example.gone", "com.example.gone"), installed), state.pickerApps)
    }

    @Test
    fun `repeated save while insertion is pending writes once`() =
        runTest {
            val dao = FakeRuleDao(emptyList())
            val viewModel = newViewModel(ruleId = 0L, dao = dao)
            viewModel.uiState.first { it.loaded }
            val insertGate = CompletableDeferred<Unit>()
            dao.insertGate = insertGate

            viewModel.setDomains("example.com")
            viewModel.save {}
            viewModel.save {}
            assertEquals(1, dao.insertCalls)

            insertGate.complete(Unit)
            runCurrent()
            viewModel.save {}
            assertEquals(1, dao.rules.size)
        }

    @Test
    fun `failed save keeps draft and allows another save without navigation`() =
        runTest {
            val dao = FakeRuleDao(emptyList())
            val viewModel = newViewModel(0L, dao)
            viewModel.uiState.first { it.loaded }
            assertFalse(viewModel.uiState.value.dirty)
            viewModel.setDomains("retained.example")
            assertTrue(viewModel.uiState.value.dirty)
            var navigations = 0
            dao.nextInsertFailure = IOException("Test insert failure")
            viewModel.save { navigations++ }
            runCurrent()
            assertFalse(viewModel.uiState.value.saving)
            assertEquals("retained.example", viewModel.uiState.value.domains)
            assertEquals(0, navigations)
            assertEquals(RuleEditorFailure.Save, viewModel.uiState.value.failure)
            viewModel.save { navigations++ }
            runCurrent()
            assertEquals("retained.example", dao.rules.single().domains)
            assertEquals(1, navigations)
        }

    @Test
    fun `failed load does not escape as an uncaught coroutine error`() =
        runTest {
            val dao = FakeRuleDao(emptyList())
            dao.nextLoadFailure = IOException("Test load failure")
            val viewModel = newViewModel(0L, dao)
            viewModel.uiState.first { it.failure != null }
            assertFalse(viewModel.uiState.value.loaded)
            assertEquals(RuleEditorFailure.Load, viewModel.uiState.value.failure)
            viewModel.retryLoad()
            viewModel.uiState.first { it.loaded }
            assertTrue(viewModel.uiState.value.loaded)
            assertNull(viewModel.uiState.value.failure)
        }

    @Test
    fun `cancelled save keeps draft and clears saving without navigation`() =
        runTest {
            val dao = FakeRuleDao(emptyList())
            val viewModel = newViewModel(0L, dao)
            viewModel.uiState.first { it.loaded }
            dao.insertGate = CompletableDeferred()
            viewModel.setDomains("cancelled.example")
            val existingJobs =
                viewModel.viewModelScope.coroutineContext[kotlinx.coroutines.Job]!!
                    .children
                    .toSet()
            var navigations = 0
            viewModel.save { navigations++ }
            val saveJob =
                viewModel.viewModelScope.coroutineContext[kotlinx.coroutines.Job]!!.children.first {
                    it !in
                        existingJobs
                }
            saveJob.cancel()
            runCurrent()
            assertFalse(viewModel.uiState.value.saving)
            assertNull(viewModel.uiState.value.failure)
            assertEquals("cancelled.example", viewModel.uiState.value.domains)
            assertEquals(0, navigations)
            assertTrue(dao.rules.isEmpty())
        }

    @Test
    fun `cancellation before save launch clears busy without writing`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val dao = FakeRuleDao(emptyList())
            val viewModel = newViewModel(0L, dao)
            viewModel.uiState.first { it.loaded }
            viewModel.setDomains("retained.example")
            val scopeJob = viewModel.viewModelScope.coroutineContext[kotlinx.coroutines.Job]!!
            val existing = scopeJob.children.toSet()
            viewModel.save {}
            scopeJob.children.first { it !in existing }.cancel()
            runCurrent()
            assertFalse(viewModel.uiState.value.saving)
            assertNull(viewModel.uiState.value.failure)
            assertEquals(0, dao.insertCalls)
        }

    @Test
    fun `offers only servers that can run beside the main one and keeps a deleted server visible`() =
        runTest {
            val relays =
                object : RelayProfileStore by FakeRelayProfileStore() {
                    override suspend fun list(): List<RelayProfileRecord> =
                        listOf(
                            RelayProfileRecord(id = "trojan", kind = RelayKindTrojan),
                            RelayProfileRecord(id = "naive", kind = RelayKindNaiveProxy),
                        )
                }
            val deleted = OutboundTag.Profile(9L)
            val builtIn = listOf(OutboundTag.Proxy, OutboundTag.Bypass, OutboundTag.Block)
            val server = OutboundTag.Profile(ruleTargetId("trojan"))
            val catalog = catalog(FakeProxyGroupRepository(), relays)

            assertEquals(builtIn + server, catalog.targets(server).map { it.tag })
            assertEquals(builtIn + server + deleted, catalog.targets(deleted).map { it.tag })
        }

    @Test
    fun `switch rejects invalid rules and preserves changes made after rendering`() =
        runTest {
            val stored = RuleEntity(id = 1, enabled = false, ports = "70000", userOrder = 4)
            val dao = FakeRuleDao(listOf(stored))
            val groups = FakeProxyGroupRepository()
            val relays = FakeRelayProfileStore()
            val routes = RoutesViewModel(RuleRepository(dao), groups, relays, catalog(groups, relays))
            routes.toggleEnabled(stored)
            runCurrent()
            assertEquals(stored, dao.rules.single())
            assertEquals(DestinationRoutingPolicyField.PORTS, routes.toggleError.value?.field)

            val changed = stored.copy(userOrder = 0, ports = "443")
            dao.update(changed)
            routes.toggleEnabled(stored)
            runCurrent()
            assertEquals(changed.copy(enabled = true), dao.rules.single())
            assertNull(routes.toggleError.value)
        }

    @Test
    fun `editor and switch reject a ninth active server`() =
        runTest {
            val rules =
                (1L..9L).map { id ->
                    RuleEntity(
                        id = id,
                        userOrder = id.toInt(),
                        enabled = id != 9L,
                        ports = "443",
                        outboundTag = OutboundTag.Profile(id),
                    )
                }
            val dao = FakeRuleDao(rules)
            val editor = newViewModel(9L, dao)
            editor.uiState.first { it.loaded }
            editor.setEnabled(true)
            editor.save { error("ninth server saved") }
            runCurrent()
            assertEquals(rules, dao.rules)
            assertEquals(
                DestinationRoutingPolicyErrorCode.TOO_MANY_SERVERS,
                editor.uiState.value.saveError
                    ?.code,
            )
            editor.setEnabled(false)
            assertNull(editor.uiState.value.saveError)

            val groups = FakeProxyGroupRepository()
            val relays = FakeRelayProfileStore()
            val routes = RoutesViewModel(RuleRepository(dao), groups, relays, catalog(groups, relays))
            routes.toggleEnabled(rules.last())
            runCurrent()
            assertEquals(rules, dao.rules)
            assertEquals(DestinationRoutingPolicyErrorCode.TOO_MANY_SERVERS, routes.toggleError.value?.code)
        }

    @Test
    fun `managed bypass cannot take a full policy past the limit`() =
        runTest {
            val rules = List(256) { RuleEntity(id = it + 1L, userOrder = it, ports = "443") }
            val dao = FakeRuleDao(rules)
            val repository = RuleRepository(dao)
            val result = runCatching { repository.saveDomainBypassList("example.org") { it.applyError() == null } }
            assertTrue(result.isFailure)
            assertEquals(rules, dao.rules)
        }

    @Test
    fun `routes list survives an undecodable relay record`() =
        runTest {
            val rule = RuleEntity(id = 3L, name = "Rule", domains = "a.example")
            val groups = FakeProxyGroupRepository()
            val relays =
                object : RelayProfileStore by FakeRelayProfileStore() {
                    override suspend fun list(): List<RelayProfileRecord> =
                        throw kotlinx.serialization.SerializationException("bad record")
                }
            val viewModel =
                RoutesViewModel(RuleRepository(FakeRuleDao(listOf(rule))), groups, relays, catalog(groups, relays))

            val state =
                kotlinx.coroutines.withContext(Dispatchers.Default) {
                    kotlinx.coroutines.withTimeout(5_000) { viewModel.uiState.first { it.rows.isNotEmpty() } }
                }

            assertEquals(listOf(3L), state.rows.map { it.rule.id })
        }

    private fun newViewModel(
        ruleId: Long,
        dao: FakeRuleDao,
        groups: FakeProxyGroupRepository = FakeProxyGroupRepository(),
    ): RuleEditorViewModel {
        val relays = FakeRelayProfileStore()
        val context = ApplicationProvider.getApplicationContext<Context>()
        return RuleEditorViewModel(
            SavedStateHandle(mapOf("ruleId" to ruleId)),
            RuleRepository(dao),
            catalog(groups, relays),
            InstalledAppCatalog(
                context,
                object : InstalledPackagesProvider {
                    override fun installedPackages(): Set<String> = emptySet()
                },
            ),
        )
    }

    private fun catalog(
        groups: ProxyGroupRepository,
        relays: RelayProfileStore,
    ): OutboundTargetCatalog =
        OutboundTargetCatalog(
            groups,
            relays,
            object : StringResolver {
                override fun getQuantityString(
                    resId: Int,
                    quantity: Int,
                    vararg formatArgs: Any,
                ): String =
                    org.robolectric.RuntimeEnvironment
                        .getApplication()
                        .resources
                        .getQuantityString(resId, quantity, *formatArgs)

                override fun getString(
                    resId: Int,
                    vararg formatArgs: Any,
                ): String = "label"
            },
        )

    private class FakeRuleDao(
        initial: List<RuleEntity>,
    ) : RuleDao() {
        val rules = initial.toMutableList()
        var insertGate: CompletableDeferred<Unit>? = null
        var insertCalls = 0
        var nextLoadFailure: IOException? = null
        var nextInsertFailure: IOException? = null

        override fun allRules(): Flow<List<RuleEntity>> =
            flow {
                nextLoadFailure?.let { failure ->
                    nextLoadFailure = null
                    throw failure
                }
                emit(rules.toList())
            }

        override suspend fun currentRules(): List<RuleEntity> = rules.toList()

        override fun enabledRules(): Flow<List<RuleEntity>> = flowOf(rules.toList())

        override fun rulesExcludingName(excludedName: String): Flow<List<RuleEntity>> = flowOf(rules.toList())

        override fun rulesByName(name: String): Flow<List<RuleEntity>> = flowOf(emptyList())

        override suspend fun findByName(name: String): RuleEntity? = null

        override suspend fun maxUserOrder(excludedName: String): Int? = null

        override suspend fun insert(rule: RuleEntity): Long {
            insertCalls++
            nextInsertFailure?.let { failure ->
                nextInsertFailure = null
                throw failure
            }
            insertGate?.await()
            rules.add(rule)
            return rules.size.toLong()
        }

        override suspend fun update(rule: RuleEntity) {
            rules.replaceAll { if (it.id == rule.id) rule else it }
        }

        override suspend fun delete(rule: RuleEntity) {
            rules.remove(rule)
        }

        override suspend fun deleteAll() {
            rules.clear()
        }

        override suspend fun resetOutboundTags(
            ruleIds: List<Long>,
            targetTag: OutboundTag,
            replacementTag: OutboundTag,
        ): Int = 0

        override suspend fun updateOrder(
            id: Long,
            order: Int,
        ) = Unit
    }

    private class FakeProxyGroupRepository(
        private val hydrationGate: CompletableDeferred<Unit>? = null,
    ) : ProxyGroupRepository {
        val listStarted = CompletableDeferred<Unit>()

        override suspend fun add(group: ProxyGroup) = Unit

        override suspend fun update(group: ProxyGroup) = Unit

        override suspend fun replaceAll(
            receipt: com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt,
            groups: List<ProxyGroup>,
        ) {
            val preparation =
                com.poyka.ripdpi.data.profile.ProfileMutationPreparation(
                    com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.Compensation,
                    receipt.authority,
                )
            list().forEach { delete(preparation, it.id) }
            groups.forEach { add(it) }
        }

        override suspend fun compensateReplacement(groups: List<ProxyGroup>) {
            replaceAll(
                com.poyka.ripdpi.testsupport
                    .testPauseAuthority()
                    .reserveStop(),
                groups,
            )
        }

        override suspend fun delete(
            preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
            id: String,
        ) = Unit

        override suspend fun list(): List<ProxyGroup> {
            listStarted.complete(Unit)
            hydrationGate?.await()
            return emptyList()
        }

        override fun groups(): Flow<List<ProxyGroup>> = flowOf(emptyList())
    }

    private class FakeRelayProfileStore : RelayProfileStore {
        override suspend fun load(profileId: String): RelayProfileRecord? = null

        override suspend fun list(): List<RelayProfileRecord> = emptyList()

        override suspend fun save(profile: RelayProfileRecord) = Unit

        override suspend fun clear(profileId: String) = Unit
    }
}
