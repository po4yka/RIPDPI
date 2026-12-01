package com.poyka.ripdpi.data

import com.poyka.ripdpi.data.profile.ProfileMutationPreparation
import com.poyka.ripdpi.data.profile.xray.XrayProviderSelectionRecord
import com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome
import com.poyka.ripdpi.data.xray.XrayProfile

interface XrayProviderMutationCoordinator {
    suspend fun upsertXrayProvider(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profileId: String,
        profile: XrayProfile,
        selection: XrayProviderSelectionRecord,
        modeAfterImage: String,
    ): ProfileMutationOutcome

    suspend fun selectNativeProvider(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        selection: XrayProviderSelectionRecord,
        modeAfterImage: String,
    ): ProfileMutationOutcome
}
