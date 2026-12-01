package com.poyka.ripdpi.data.awg

import com.poyka.ripdpi.data.profile.ProfileMutationPreparation
import com.poyka.ripdpi.data.runtime.state.ProfileActivationReceipt
import com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome
import com.poyka.ripdpi.data.runtime.state.RuntimeStopReceipt

/** Provider pointer changes are journaled by the profile owner, outside native/service callbacks. */
interface StandaloneAwgMutationCoordinator {
    suspend fun activateStandaloneAwg(
        preparation: ProfileMutationPreparation,
        profileId: String,
    ): ProfileMutationOutcome

    suspend fun compensateStandaloneAwg(
        receipt: ProfileActivationReceipt,
        expectedProfileId: String,
    ): Boolean

    suspend fun clearStandaloneAwg(
        receipt: RuntimeStopReceipt,
        expectedProfileId: String,
    ): Boolean
}
