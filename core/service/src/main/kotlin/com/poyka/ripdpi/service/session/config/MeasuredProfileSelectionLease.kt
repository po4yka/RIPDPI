package com.poyka.ripdpi.service.session.config

import com.poyka.ripdpi.data.ProfileUtilitySelectionLease

/** Completed HTTP measurement and its immutable input proof, retained only until applied or rejected. */
interface MeasuredProfileSelectionLease : ProfileUtilitySelectionLease {
    val configurationProof: CandidateConfigurationProof
}
