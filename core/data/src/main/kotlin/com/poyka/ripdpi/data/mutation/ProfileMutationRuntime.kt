package com.poyka.ripdpi.data.mutation

import com.poyka.ripdpi.data.ProfileMutationGenerationPublisher
import com.poyka.ripdpi.data.WarpRuntimeMutationRevisions
import com.poyka.ripdpi.data.awg.StandaloneAwgMutationCoordinator
import com.poyka.ripdpi.data.database.ProfileDatabase
import com.poyka.ripdpi.data.profile.selector.SelectorActiveGroupStore
import com.poyka.ripdpi.data.runtime.PauseIntentAuthority
import kotlinx.coroutines.sync.Mutex

internal class ProfileMutationRuntime(
    val stores: ProfileMutationStores,
    val database: ProfileDatabase,
    val mutationGeneration: ProfileMutationGenerationPublisher,
    val pauseAuthority: PauseIntentAuthority,
    val activeGroup: SelectorActiveGroupStore,
) {
    val warpRevisions = WarpRuntimeMutationRevisions()
    val mutex = Mutex()
    val intentProjection = ProfileMutationIntentProjection()
    val catalog = ProfileUtilityCatalogPublisher(database, pauseAuthority, stores)
    val afterImageWriter = ProfileMutationAfterImageWriter(this)
    val standalone: StandaloneAwgMutationCoordinator = StandaloneAwgMutations(this)
    val subscriptionRefresh: SubscriptionRefreshMutationCoordinator = SubscriptionRefreshMutations(this)

    /** The last explicit switch's before-image, held under [mutex]. A crash drops it, so the switched rows stay. */
    var switchRevert: SwitchRevertIntent? = null

    suspend fun recover() {
        database.initialize()
        pauseAuthority.initializeAfterMigration()
        catalog.publish()
    }
}
