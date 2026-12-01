package com.poyka.ripdpi.data.profile

import com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef
import com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin

/** Captured before an editor/import/enrollment operation suspends; never replaced after replay. */
data class ProfileMutationPreparation(
    val origin: ProfileMutationOrigin,
    val expectedPauseAuthority: PauseAuthorityRef,
)
