package com.poyka.ripdpi.data

import com.poyka.ripdpi.data.profile.PauseMutationPreparationSource
import com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt

/** Migration and consistent reads share the profile database and mutation authority. */
interface ProfileMutationRecoveryAccess : PauseMutationPreparationSource {
    suspend fun recover() = readRecovered { Unit }

    suspend fun <T> readRecovered(block: suspend () -> T): T

    suspend fun runReset(block: suspend (DurableCommandReceipt) -> Unit): DurableCommandReceipt
}
