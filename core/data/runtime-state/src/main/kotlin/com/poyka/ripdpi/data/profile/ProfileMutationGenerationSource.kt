package com.poyka.ripdpi.data.profile

import kotlinx.coroutines.flow.StateFlow

/** Invalidates consumers only after a catalog mutation or recovery has completed durably. */
interface ProfileMutationGenerationSource {
    val generation: StateFlow<Long>
}
