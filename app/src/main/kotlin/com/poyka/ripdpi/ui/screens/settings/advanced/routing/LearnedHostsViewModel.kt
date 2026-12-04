package com.poyka.ripdpi.ui.screens.settings.advanced.routing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.poyka.ripdpi.service.session.config.LearnedHostActionResult
import com.poyka.ripdpi.service.session.config.LearnedHostCursor
import com.poyka.ripdpi.service.session.config.LearnedHostEntry
import com.poyka.ripdpi.service.session.config.LearnedHostList
import com.poyka.ripdpi.service.session.config.LearnedHostsController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

internal data class LearnedHostsUiState(
    val query: String = "",
    val hosts: ImmutableList<LearnedHostEntry> = persistentListOf(),
    val next: LearnedHostCursor? = null,
    val loading: Boolean = true,
    val failed: Boolean = false,
    val changing: Boolean = false,
    val notice: Pair<String, LearnedHostActionResult>? = null,
)

private const val SearchDelayMillis = 250L

@HiltViewModel
internal class LearnedHostsViewModel
    @Inject
    constructor(
        private val controller: LearnedHostsController,
    ) : ViewModel() {
        private val state = MutableStateFlow(LearnedHostsUiState())
        val uiState = state.asStateFlow()
        private var readJob: Job? = null

        fun refresh() = read(state.value.query)

        fun search(query: String) = read(query, delaySearch = true)

        fun more() {
            state.value.next?.let { read(state.value.query, after = it) }
        }

        fun forget(host: LearnedHostEntry) = change(host, controller::forget)

        fun recheck(host: LearnedHostEntry) = change(host, controller::recheck)

        private fun read(
            query: String,
            after: LearnedHostCursor? = null,
            delaySearch: Boolean = false,
        ) {
            val previous = state.value
            if (previous.changing) return
            readJob?.cancel()
            val base = if (after == null) LearnedHostsUiState(query = query) else previous
            state.value = base.copy(loading = true, failed = false)
            readJob =
                viewModelScope.launch {
                    if (delaySearch) delay(SearchDelayMillis)
                    load(base, after)
                }
        }

        private suspend fun load(
            base: LearnedHostsUiState,
            after: LearnedHostCursor?,
        ) {
            val result = controller.list(after, base.query)
            currentCoroutineContext().ensureActive()
            state.value =
                when (result) {
                    is LearnedHostList.Available -> {
                        base.copy(
                            hosts = (base.hosts + result.hosts).toImmutableList(),
                            next = result.next,
                            loading = false,
                        )
                    }

                    LearnedHostList.Failed -> {
                        base.copy(loading = false, failed = true)
                    }
                }
        }

        private fun change(
            host: LearnedHostEntry,
            operation: suspend (LearnedHostEntry) -> LearnedHostActionResult,
        ) {
            if (state.value.loading || state.value.changing) return
            state.value = state.value.copy(changing = true, notice = null)
            viewModelScope.launch {
                val result = operation(host)
                load(LearnedHostsUiState(query = state.value.query, notice = host.host to result), after = null)
            }
        }
    }
