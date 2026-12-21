package com.poyka.ripdpi.data.store

import com.poyka.ripdpi.data.ProfileUtilityCatalog
import com.poyka.ripdpi.data.mutation.ProfileMutationRecoveryCoordinator
import com.poyka.ripdpi.data.mutation.ProfileMutationStores
import com.poyka.ripdpi.data.runtime.AppCoroutineDispatchers
import com.poyka.ripdpi.data.runtime.PauseIntentAuthority
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProfileUtilityCatalogReader
    @Inject
    constructor(
        private val recovery: ProfileMutationRecoveryCoordinator,
        private val stores: ProfileMutationStores,
        private val authority: PauseIntentAuthority,
        private val dispatchers: AppCoroutineDispatchers,
    ) {
        /** Mandatory recovery publishes one committed snapshot for all collectors. */
        fun observe(): Flow<ProfileUtilityCatalog> =
            flow {
                recovery.recover()
                emitAll(
                    combine(stores.publishedCatalog, authority.states) { catalog, state ->
                        val utility = state?.profileUtility
                        if (utility?.catalogReady == false) recovery.recoverInvalidatedCatalog()
                        catalog?.takeIf { utility?.catalogReady == true && utility.catalogGeneration == it.generation }
                    }.filterNotNull().distinctUntilChanged(),
                )
            }.flowOn(dispatchers.io)
    }
