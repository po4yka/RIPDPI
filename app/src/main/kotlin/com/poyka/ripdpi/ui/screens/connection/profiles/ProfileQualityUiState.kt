package com.poyka.ripdpi.ui.screens.connection.profiles

import com.poyka.ripdpi.data.profile.quality.ProfileQualityBudget
import com.poyka.ripdpi.data.profile.quality.ProfileQualityDecision
import com.poyka.ripdpi.data.profile.quality.ProfileQualityKey
import com.poyka.ripdpi.data.profile.quality.ProfileQualityObservation
import com.poyka.ripdpi.data.profile.quality.ProfileQualitySnapshot
import com.poyka.ripdpi.data.runtime.state.ProfileUtilityReference

internal data class ProfileQualityUiState(
    val observation: ProfileQualityObservation?,
    val budget: ProfileQualityBudget?,
    val decision: ProfileQualityDecision?,
)

internal fun ProfileQualitySnapshot.forProfile(reference: ProfileUtilityReference): ProfileQualityUiState? {
    if (reference !is ProfileUtilityReference.SelectorMember) return null
    val observation = observations[ProfileQualityKey(reference.groupId, reference.memberId)]
    val budget = budgets[reference.groupId]
    val decision = decisions[reference.groupId]
    return if (observation == null && budget == null && decision == null) {
        null
    } else {
        ProfileQualityUiState(observation, budget, decision)
    }
}
