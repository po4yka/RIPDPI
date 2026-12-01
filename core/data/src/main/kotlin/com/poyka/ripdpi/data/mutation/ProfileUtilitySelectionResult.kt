package com.poyka.ripdpi.data.mutation

import com.poyka.ripdpi.data.runtime.state.ProfileActivationReceipt

sealed interface ProfileUtilitySelectionResult {
    data object Superseded : ProfileUtilitySelectionResult

    data class Selected(
        val receipt: ProfileActivationReceipt,
        val catalogGeneration: Long,
    ) : ProfileUtilitySelectionResult
}
