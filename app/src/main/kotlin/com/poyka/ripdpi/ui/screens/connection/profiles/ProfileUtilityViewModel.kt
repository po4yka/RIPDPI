package com.poyka.ripdpi.ui.screens.connection.profiles

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.poyka.ripdpi.data.ProfileMutationRecoveryAccess
import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.data.profile.selector.SelectorSelectionStore
import com.poyka.ripdpi.data.runtime.PauseIntentAuthority
import com.poyka.ripdpi.data.runtime.state.AppliedRuntimeConfigurationSource
import com.poyka.ripdpi.data.runtime.state.ProfileUtilityReference
import com.poyka.ripdpi.data.store.ProfileUtilityCatalog
import com.poyka.ripdpi.data.store.ProfileUtilityCatalogReader
import com.poyka.ripdpi.platform.AppClock
import com.poyka.ripdpi.service.platform.network.ConnectivityCheckProbeUrl
import com.poyka.ripdpi.service.runtime.activation.CandidateRelayMeasurements
import com.poyka.ripdpi.service.runtime.activation.CandidateXrayMeasurements
import com.poyka.ripdpi.service.runtime.activation.MeasuredProfileActivationFailure
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import javax.inject.Inject

@HiltViewModel
internal class ProfileUtilityViewModel
    @Inject
    constructor(
        catalog: ProfileUtilityCatalogReader,
        private val authority: PauseIntentAuthority,
        private val recovery: ProfileMutationRecoveryAccess,
        applied: AppliedRuntimeConfigurationSource,
        private val measurement: ProfileUtilityMeasurementCoordinator,
        private val selection: com.poyka.ripdpi.service.runtime.activation.MeasuredProfileActivationCoordinator,
        private val native: CandidateRelayMeasurements,
        private val xray: CandidateXrayMeasurements,
        quality: com.poyka.ripdpi.data.profile.quality.ProfileQualityStore,
        groups: ProxyGroupRepository,
        private val selectorSelections: SelectorSelectionStore,
        private val clock: AppClock,
    ) : ViewModel() {
        private val failure = MutableStateFlow<ProfileUtilityFailure?>(null)
        private val results = MutableStateFlow<Map<ProfileUtilityReference, ProfileMeasurementUiState>>(emptyMap())

        // The relay probe's own target, so a check works before the user edits anything.
        private val url = MutableStateFlow(ConnectivityCheckProbeUrl)
        private var operation: Job? = null

        @Volatile private var operationToken: Any = Any()
        private val catalogReload = MutableStateFlow(0L)

        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        private val committedCatalog =
            catalogReload
                .flatMapLatest {
                    catalog
                        .observe()
                        .map<ProfileUtilityCatalog, CatalogObservation> {
                            CatalogObservation.Ready(it)
                        }.onStart { emit(CatalogObservation.Loading) }
                        .catch {
                            if (it is CancellationException) throw it
                            failure.value = ProfileUtilityFailure.Persistence
                            emit(CatalogObservation.Failed)
                        }
                }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CatalogObservation.Loading)
        private val cleanup = combine(native.cleanupPending, xray.cleanupPending) { n, x -> n || x }

        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        private val automaticGroups =
            groups.groups().flatMapLatest { all ->
                val failover = all.filter { it.isSelector && it.failover != null }
                if (failover.isEmpty()) {
                    flowOf(persistentMapOf())
                } else {
                    combine(
                        failover.map { group ->
                            selectorSelections.selection(group.id).map { group.id to !it.isManual }
                        },
                    ) { it.toMap().toImmutableMap() }
                }
            }
        private val command =
            combine(results, url, failure, quality.state, automaticGroups) { r, u, f, q, auto ->
                CommandState(r, u, f, q, auto)
            }
        val uiState =
            combine(
                committedCatalog,
                authority.states,
                applied.applications,
                cleanup,
                command,
            ) { observation, a, applications, pending, work ->
                val c = (observation as? CatalogObservation.Ready)?.catalog
                ProfileUtilityUiState(
                    catalogGeneration = c?.generation ?: 0,
                    profiles =
                        if (c != null &&
                            a != null
                        ) {
                            profileUtilityItems(c, a.profileUtility, applications, work.results, work.quality)
                        } else {
                            persistentListOf()
                        },
                    probeUrl = work.url,
                    catalogState =
                        when (observation) {
                            CatalogObservation.Loading -> ProfileCatalogState.Loading
                            CatalogObservation.Failed -> ProfileCatalogState.Failed
                            is CatalogObservation.Ready -> ProfileCatalogState.Ready
                        },
                    canMeasure = work.url.toHttpUrlOrNull() != null,
                    cleanupPending = pending,
                    failure =
                        if (observation ==
                            CatalogObservation.Failed
                        ) {
                            ProfileUtilityFailure.Persistence
                        } else {
                            work.failure
                        },
                    automaticGroups = work.automaticGroups,
                )
            }.stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5_000),
                ProfileUtilityUiState(0, persistentListOf(), url.value, ProfileCatalogState.Loading, true, false, null),
            )

        fun retryCatalog() {
            if (committedCatalog.value != CatalogObservation.Failed) return
            failure.value = null
            catalogReload.update { it + 1 }
        }

        fun updateUrl(value: String) {
            if (value != url.value) cancel()
            url.value = value
        }

        fun favorite(
            reference: ProfileUtilityReference,
            generation: Long,
            value: Boolean,
        ) = command {
            recovery.readRecovered {
                authority.linearize {
                    val utility = checkNotNull(authority.states.value).profileUtility
                    check(utility.catalogReady && utility.catalogGeneration == generation) { "Catalog changed" }
                    authority.profileUtility.setFavorite(reference, value)
                }
            }
        }

        fun check(reference: ProfileUtilityReference) = measure(reference, select = false)

        fun checkAndSelect(reference: ProfileUtilityReference) = measure(reference, select = true)

        fun checkAndSelectFastest() {
            cancel()
            val token = operationToken
            val catalog = (committedCatalog.value as? CatalogObservation.Ready)?.catalog
            val original = authority.states.value?.let { authority.snapshotAuthority() }
            val capturedUrl = url.value
            val scope = measurement.captureOperationScope()
            operation =
                command {
                    if (catalog == null || original == null) {
                        failure.value = ProfileUtilityFailure.Persistence
                    } else {
                        val current: suspend () -> Boolean = {
                            val scopeCurrent = scope()
                            val utility = authority.states.value?.profileUtility
                            scopeCurrent && token === operationToken && authority.snapshotAuthority() == original &&
                                utility?.catalogReady == true && utility.catalogGeneration == catalog.generation
                        }
                        try {
                            val rejected =
                                ProfileFastestSelectionOperation(measurement, selection, clock).run(
                                    catalog.entries.map { it.reference },
                                    capturedUrl,
                                    current,
                                ) { reference, value -> publishMeasurement(token, reference, value) }
                            if (token === operationToken) failure.value = rejected
                        } finally {
                            clearChecking(token)
                        }
                    }
                }
        }

        fun resumeAutomatic(groupId: String) = command { selectorSelections.resumeAutomatic(groupId) }

        fun cancel() {
            operationToken = Any()
            operation?.cancel()
            operation = null
            results.update { current -> current.filterValues { it != ProfileMeasurementUiState.Checking } }
        }

        fun retryCleanup() =
            command {
                native.retryCleanup()
                xray.retryCleanup()
            }

        private fun measure(
            reference: ProfileUtilityReference,
            select: Boolean,
        ) {
            cancel()
            val capturedUrl = url.value
            val token = operationToken
            operation =
                command {
                    publishMeasurement(token, reference, ProfileMeasurementUiState.Checking)
                    try {
                        when (val checked = measurement.check(reference, capturedUrl)) {
                            is ProfileUtilityCheckResult.Failed -> {
                                publishMeasurement(token, reference, ProfileMeasurementUiState.Failed(checked.reason))
                            }

                            is ProfileUtilityCheckResult.Measured -> {
                                if (token !== operationToken) return@command
                                val observedAtMillis = clock.wallMillis()
                                val rejected =
                                    if (select) {
                                        selection.select(checked.lease)?.let { domain ->
                                            when (domain) {
                                                MeasuredProfileActivationFailure.EnvironmentChanged -> {
                                                    ProfileUtilityFailure.EnvironmentChanged
                                                }

                                                MeasuredProfileActivationFailure.SelectionFailed -> {
                                                    ProfileUtilityFailure.SelectionFailed
                                                }
                                            }
                                        }
                                    } else {
                                        null
                                    }
                                publishMeasurement(
                                    token,
                                    reference,
                                    if (rejected == null) {
                                        ProfileMeasurementUiState.Measured(
                                            checked.latencyMillis,
                                            observedAtMillis,
                                        )
                                    } else {
                                        ProfileMeasurementUiState.Failed(rejected)
                                    },
                                )
                            }
                        }
                    } finally {
                        results.update { current ->
                            if (token === operationToken && current[reference] == ProfileMeasurementUiState.Checking) {
                                current - reference
                            } else {
                                current
                            }
                        }
                    }
                }
        }

        private fun clearChecking(token: Any) {
            results.update { current ->
                if (token === operationToken) {
                    current.filterValues { it != ProfileMeasurementUiState.Checking }
                } else {
                    current
                }
            }
        }

        private sealed interface CatalogObservation {
            data object Loading : CatalogObservation

            data object Failed : CatalogObservation

            class Ready(
                val catalog: com.poyka.ripdpi.data.store.ProfileUtilityCatalog,
            ) : CatalogObservation
        }

        private fun publishMeasurement(
            token: Any,
            reference: ProfileUtilityReference,
            value: ProfileMeasurementUiState,
        ) {
            results.update { current -> if (token === operationToken) current + (reference to value) else current }
        }

        private fun command(block: suspend () -> Unit) =
            viewModelScope.launch(Dispatchers.IO) {
                failure.value = null
                try {
                    block()
                } catch (
                    cancelled: CancellationException,
                ) {
                    throw cancelled
                } catch (
                    // Room, DataStore and the probes can throw any runtime exception (SQLiteException,
                    // SecurityException); an uncaught one in viewModelScope kills the process.
                    _: Exception,
                ) {
                    failure.value = ProfileUtilityFailure.Persistence
                }
            }

        private class CommandState(
            val results: Map<ProfileUtilityReference, ProfileMeasurementUiState>,
            val url: String,
            val failure: ProfileUtilityFailure?,
            val quality: com.poyka.ripdpi.data.profile.quality.ProfileQualitySnapshot,
            val automaticGroups: ImmutableMap<String, Boolean>,
        )
    }
