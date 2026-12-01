package com.poyka.ripdpi.data.mutation

import com.poyka.ripdpi.data.Subscription
import com.poyka.ripdpi.data.database.ProfileRows
import com.poyka.ripdpi.data.profile.ProfileMutationFamily
import com.poyka.ripdpi.data.profile.ProfileMutationPreparation
import com.poyka.ripdpi.data.profile.WarpCredentials
import com.poyka.ripdpi.data.profile.WarpProfile
import com.poyka.ripdpi.data.profile.selector.SelectorChoiceOrigin
import com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt
import com.poyka.ripdpi.data.runtime.state.ProfileActivationReceipt
import com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin
import com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome
import com.poyka.ripdpi.data.secret.loadReplaceableCredential
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

/** A profile operation has one SQLite commit; runtime publication follows that commit. */
internal class ProfileMutationAfterImageWriter(
    private val runtime: ProfileMutationRuntime,
) {
    suspend fun execute(
        preparation: ProfileMutationPreparation,
        intent: ProfileMutationIntent,
    ) = runtime.mutex.withLock {
        runtime.recover()
        executeRecovered(preparation, intent)
    }

    // Reservation cleanup must also run for cancellation and fatal failures before rethrowing.
    @Suppress("TooGenericExceptionCaught")
    suspend fun executeRecovered(
        preparation: ProfileMutationPreparation,
        intent: ProfileMutationIntent,
        validate: (com.poyka.ripdpi.data.database.ProfileRows) -> Unit = {},
    ): ProfileMutationOutcome {
        var reserved: ProfileActivationReceipt? = null
        if (intent.affectsUtilityCatalog()) runtime.catalog.invalidate()
        try {
            val committed =
                runtime.database.withAuthority(
                    runtime.pauseAuthority,
                    afterCommit = { committed ->
                        committed.replacedSelectorChoices.forEach { groupId ->
                            runtime.activeGroup.publishCommittedChoice(groupId, SelectorChoiceOrigin.Reconstruction)
                        }
                        if (intent is SelectorSelectIntent) {
                            val reservation = committed.outcome as? ProfileMutationOutcome.Reserved
                            val receipt = reservation?.receipt as? ProfileActivationReceipt
                            receipt?.let {
                                runtime.activeGroup.publishCommittedChoice(
                                    intent.groupId,
                                    SelectorChoiceOrigin.Manual(it),
                                )
                            }
                        }
                    },
                ) { rows ->
                    validate(rows)
                    val before =
                        (intent as? WarpUpsertIntent)?.let {
                            loadReplaceableCredential { rows.warpCredentials.load(it.profile.id) }
                        }
                    val beforeProfile = (intent as? WarpUpsertIntent)?.let { rows.warpProfiles.load(it.profile.id) }
                    val outcome =
                        runtime.pauseAuthority.invalidateForMutation(
                            preparation.origin,
                            UUID.randomUUID().toString(),
                            preparation.expectedPauseAuthority,
                        )
                    val writer = ProfileMutationRowWriter(rows, runtime.pauseAuthority)
                    reserved = (outcome as? ProfileMutationOutcome.Reserved)?.receipt as? ProfileActivationReceipt
                    var revert: SwitchRevertIntent? = null
                    if (intent.ownsProviderSelection(preparation.origin)) {
                        reserved?.let { receipt ->
                            if (intent is SelectorSelectIntent) {
                                revert =
                                    rows.captureSwitch(receipt, intent.groupId) { writer.applyOwned(intent, receipt) }
                            } else {
                                writer.applyOwned(intent, receipt)
                            }
                        }
                    } else {
                        writer.apply(intent)
                    }
                    CommittedMutation(outcome, before, beforeProfile, writer.replacedSelectorChoices, revert)
                }
            committed.revert?.let { runtime.switchRevert = it }
            publishCommittedWarpRevision(runtime.warpRevisions, intent, committed.before, committed.beforeProfile)
            runtime.catalog.publish()
            runtime.mutationGeneration.completed()
            return committed.outcome
        } catch (failure: Throwable) {
            reserved?.let { runtime.pauseAuthority.cancelProfileActivation(it) }
            withContext(NonCancellable) {
                runCatching { runtime.catalog.publish() }.exceptionOrNull()?.let(failure::addSuppressed)
            }
            throw failure
        }
    }

    suspend fun executeOwnedMetadata(
        receipt: DurableCommandReceipt,
        intent: ProfileMutationIntent,
    ): Boolean {
        val committed =
            runtime.database.withAuthority(runtime.pauseAuthority) { rows ->
                if (!runtime.pauseAuthority.isCurrent(receipt)) {
                    false
                } else {
                    ProfileMutationRowWriter(rows, runtime.pauseAuthority).apply(intent)
                    true
                }
            }
        if (committed) {
            runtime.catalog.publish()
            runtime.mutationGeneration.completed()
        }
        return committed && runtime.pauseAuthority.isCurrent(receipt)
    }
}

private data class CommittedMutation(
    val outcome: ProfileMutationOutcome,
    val before: WarpCredentials?,
    val beforeProfile: WarpProfile?,
    val replacedSelectorChoices: List<String>,
    val revert: SwitchRevertIntent?,
)

internal fun ProfileMutationIntent.ownsProviderSelection(origin: ProfileMutationOrigin): Boolean =
    when (this) {
        is SelectorSelectIntent, is StandaloneAwgSelectIntent -> true
        is RelayUpsertIntent -> importedGroup != null && origin == ProfileMutationOrigin.ExplicitActivation
        is WarpUpsertIntent -> activate && origin == ProfileMutationOrigin.ExplicitActivation
        else -> false
    }

/** Utility references cover native relay/Xray catalogs and selector members, not WARP/AWG provisioning stores. */
internal fun ProfileMutationIntent.affectsUtilityCatalog(): Boolean =
    when (family) {
        ProfileMutationFamily.Relay, ProfileMutationFamily.Xray, ProfileMutationFamily.Backup,
        ProfileMutationFamily.Subscription,
        -> true

        ProfileMutationFamily.Warp, ProfileMutationFamily.Awg -> false
    }
