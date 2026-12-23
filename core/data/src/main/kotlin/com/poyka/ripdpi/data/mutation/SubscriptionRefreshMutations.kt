package com.poyka.ripdpi.data.mutation

import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.Subscription
import com.poyka.ripdpi.data.awg.AwgProfileEntity
import com.poyka.ripdpi.data.awg.AwgSecrets
import com.poyka.ripdpi.data.profile.ProfileMutationFamily
import com.poyka.ripdpi.data.profile.ProfileMutationPreparation
import com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin
import com.poyka.ripdpi.data.withNewOwnershipGeneration
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Immutable row/credential pair prepared only after the captured group has passed its ownership check. */
data class SubscriptionAwgWrite(
    val profile: AwgProfileEntity,
    val secrets: AwgSecrets,
)

/** Group metadata and AWG identities are derived together from the same canonical prepared rows. */
data class PreparedSubscriptionRefresh(
    val replacement: ProxyGroup,
    val awgWrites: List<SubscriptionAwgWrite>,
    val removedAwgIds: List<String> = emptyList(),
)

interface SubscriptionRefreshMutationCoordinator {
    suspend fun importSubscriptionAwg(prepare: suspend () -> List<SubscriptionAwgWrite>): List<SubscriptionAwgWrite>

    /** Checks group ownership before preparation; commits AWG identities and groups together. */
    suspend fun commitSubscriptionRefresh(
        expected: ProxyGroup,
        prepare: suspend () -> PreparedSubscriptionRefresh,
    ): Boolean
}

/** Shares the recovery lock with source edits, deletion, reset, and every other profile mutation. */
internal class SubscriptionRefreshMutations(
    private val runtime: ProfileMutationRuntime,
) : SubscriptionRefreshMutationCoordinator {
    private val mutex get() = runtime.mutex
    private val groups get() = runtime.stores.groupCatalog
    private val authority get() = runtime.pauseAuthority
    private val writer get() = runtime.afterImageWriter

    override suspend fun importSubscriptionAwg(
        prepare: suspend () -> List<SubscriptionAwgWrite>,
    ): List<SubscriptionAwgWrite> =
        mutex.withLock {
            runtime.recover()
            val writes = prepare()
            require(writes.isNotEmpty())
            writer.executeRecovered(
                ProfileMutationPreparation(ProfileMutationOrigin.SubscriptionRefresh, authority.reference()),
                AwgImportIntent(writes.map { it.toIntent() }),
            )
            writes
        }

    override suspend fun commitSubscriptionRefresh(
        expected: ProxyGroup,
        prepare: suspend () -> PreparedSubscriptionRefresh,
    ): Boolean =
        mutex.withLock {
            runtime.recover()
            val current = groups.snapshot()
            if (current.singleOrNull { it.id == expected.id } != expected) return@withLock false
            if (expected.subscription == null || expected.ownershipGeneration.isBlank()) return@withLock false
            val prepared = prepare()
            val replacement = prepared.replacement
            require(replacement.id == expected.id && replacement.subscription != null)
            val accepted = replacement.withNewOwnershipGeneration()
            val intent =
                SubscriptionRefreshIntent(
                    current.map { if (it.id == expected.id) accepted else it },
                    prepared.awgWrites.map { it.toIntent() },
                    ownershipVersion = 1,
                    removedAwgIds = prepared.removedAwgIds,
                )
            writer.executeRecovered(
                ProfileMutationPreparation(ProfileMutationOrigin.SubscriptionRefresh, authority.reference()),
                intent,
            )
            true
        }
}

private fun SubscriptionAwgWrite.toIntent() =
    with(profile) { AwgUpsertIntent(id, name, requestJson, updatedAt, secrets) }

@Serializable
@SerialName("awg_import")
internal data class AwgImportIntent(
    val profiles: List<AwgUpsertIntent>,
) : ProfileMutationIntent {
    override val family: ProfileMutationFamily = ProfileMutationFamily.Awg
}

@Serializable
@SerialName("subscription_refresh")
internal data class SubscriptionRefreshIntent(
    val groups: List<ProxyGroup>,
    val awgProfiles: List<AwgUpsertIntent>,
    val ownershipVersion: Int = 0,
    val removedAwgIds: List<String> = emptyList(),
) : ProfileMutationIntent {
    override val family: ProfileMutationFamily = ProfileMutationFamily.Subscription
}
