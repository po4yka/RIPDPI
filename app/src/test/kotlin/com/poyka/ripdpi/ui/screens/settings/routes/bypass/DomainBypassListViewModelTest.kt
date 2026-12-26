package com.poyka.ripdpi.ui.screens.settings.routes.bypass

import com.poyka.ripdpi.data.rules.DomainBypassList
import com.poyka.ripdpi.data.rules.OutboundTag
import com.poyka.ripdpi.data.rules.RuleDao
import com.poyka.ripdpi.data.rules.RuleEntity
import com.poyka.ripdpi.data.rules.RuleRepository
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DomainBypassListViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `a failed move to the rule editor reports failure instead of crashing`() =
        runTest {
            val existing = RuleEntity(id = 4L, name = DomainBypassList.ManagedBypassRuleName, domains = "a.example")
            // The fake DAO's update() throws, like a Room write that fails.
            val viewModel = DomainBypassListViewModel(RuleRepository(FakeRuleDao(existing = existing)))
            val results = mutableListOf<Boolean>()

            viewModel.moveToRuleEditor("Moved") { results += it }
            advanceUntilIdle()

            assertEquals(listOf(false), results)
        }

    @Test
    fun `a failed save reports failure instead of a confirmation`() =
        runTest {
            // The fake DAO's insert() throws, like a Room write that fails.
            val viewModel = DomainBypassListViewModel(RuleRepository(FakeRuleDao()))
            runCurrent()
            viewModel.updateDraft("example.com")
            var failures = 0
            var confirmations = 0

            viewModel.save(onFailed = { failures++ }) { confirmations++ }
            runCurrent()

            assertEquals(1, failures)
            assertEquals(0, confirmations)
        }

    @Test
    fun `repository refresh does not replace unsaved draft`() =
        runTest {
            val dao = FakeRuleDao()
            val viewModel = DomainBypassListViewModel(RuleRepository(dao))
            runCurrent()

            viewModel.updateDraft("example.com")
            dao.emitManagedRules()
            runCurrent()

            assertEquals("example.com", viewModel.uiState.value.text)
        }

    @Test
    fun `invalid-only draft does not report saved or cleared`() =
        runTest {
            val viewModel = DomainBypassListViewModel(RuleRepository(FakeRuleDao()))
            runCurrent()
            viewModel.updateDraft("bad domain")
            var confirmations = 0

            viewModel.save { confirmations++ }
            runCurrent()

            assertEquals(0, confirmations)
        }

    @Test
    fun `save before draft hydration does not clear existing rule`() =
        runTest {
            val existing =
                RuleEntity(
                    id = 42L,
                    name = DomainBypassList.ManagedBypassRuleName,
                    domains = "example.com",
                    outboundTag = OutboundTag.Bypass,
                )
            val dao = FakeRuleDao(initialRules = null, existing = existing)
            val viewModel = DomainBypassListViewModel(RuleRepository(dao))
            runCurrent()
            var confirmations = 0

            viewModel.save { confirmations++ }
            runCurrent()

            assertEquals(0, confirmations)
            assertEquals(0, dao.deletions)
        }

    private class FakeRuleDao(
        initialRules: List<RuleEntity>? = emptyList(),
        private val existing: RuleEntity? = null,
    ) : RuleDao() {
        private val managedRules =
            MutableSharedFlow<List<RuleEntity>>(replay = 1).apply { initialRules?.let(::tryEmit) }
        var deletions = 0

        fun emitManagedRules() {
            managedRules.tryEmit(emptyList())
        }

        override suspend fun deleteAll() = Unit

        override fun allRules(): Flow<List<RuleEntity>> = flowOf(emptyList())

        override suspend fun currentRules(): List<RuleEntity> = emptyList()

        override fun enabledRules(): Flow<List<RuleEntity>> = flowOf(emptyList())

        override fun rulesExcludingName(excludedName: String): Flow<List<RuleEntity>> = flowOf(emptyList())

        override fun rulesByName(name: String): Flow<List<RuleEntity>> = managedRules

        override suspend fun findByName(name: String): RuleEntity? = existing

        override suspend fun maxUserOrder(excludedName: String): Int? = null

        override suspend fun insert(rule: RuleEntity): Long = error("not used")

        override suspend fun update(rule: RuleEntity) = error("not used")

        override suspend fun delete(rule: RuleEntity) {
            deletions++
        }

        override suspend fun resetOutboundTags(
            ruleIds: List<Long>,
            targetTag: OutboundTag,
            replacementTag: OutboundTag,
        ): Int = error("not used")

        override suspend fun updateOrder(
            id: Long,
            order: Int,
        ) = error("not used")
    }
}
