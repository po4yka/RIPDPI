package com.poyka.ripdpi.ui.screens.settings.advanced.routing

import com.poyka.ripdpi.service.session.config.LearnedHostActionResult
import com.poyka.ripdpi.service.session.config.LearnedHostCursor
import com.poyka.ripdpi.service.session.config.LearnedHostEntry
import com.poyka.ripdpi.service.session.config.LearnedHostList
import com.poyka.ripdpi.service.session.config.LearnedHostsController
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LearnedHostsViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @Test
    fun `a failed page keeps its cursor and searching starts from the full store`() =
        runTest {
            val entries =
                listOf("a.example", "b.example", "c.example").map { name ->
                    LearnedHostEntry("wifi", name, true, emptyList(), emptyMap(), 0, null, null, null)
                }
            var fail = false
            val controller =
                object : LearnedHostsController {
                    override suspend fun list(
                        after: LearnedHostCursor?,
                        query: String,
                    ): LearnedHostList {
                        if (fail) return LearnedHostList.Failed
                        val matches =
                            entries.filter {
                                it.host.contains(query) &&
                                    (after == null || it.host > after.host)
                            }
                        val first = matches.take(1)
                        val next =
                            first.lastOrNull()?.takeIf { matches.size > 1 }?.let {
                                LearnedHostCursor(
                                    it.scope,
                                    it.host,
                                )
                            }
                        return LearnedHostList.Available(first, next)
                    }

                    override suspend fun recheck(host: LearnedHostEntry): LearnedHostActionResult =
                        error("Unexpected recheck")

                    override suspend fun forget(host: LearnedHostEntry): LearnedHostActionResult =
                        error("Unexpected forget")
                }
            val viewModel = LearnedHostsViewModel(controller)
            viewModel.refresh()
            val first = viewModel.uiState.value
            assertEquals(listOf(entries[0]), first.hosts)
            fail = true
            viewModel.more()
            assertTrue(viewModel.uiState.value.failed)
            assertEquals(first.next, viewModel.uiState.value.next)
            assertEquals(first.hosts, viewModel.uiState.value.hosts)
            fail = false
            viewModel.more()
            assertEquals(entries.take(2), viewModel.uiState.value.hosts)
            viewModel.search("a.")
            viewModel.search("c.")
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.failed)
            assertEquals(listOf(entries.last()), viewModel.uiState.value.hosts)
        }
}
