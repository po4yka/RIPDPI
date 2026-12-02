package com.poyka.ripdpi.ui.screens.status.pause

import com.poyka.ripdpi.data.runtime.state.PausePhase

data class StatusPauseUiState(
    val available: Boolean = false,
    val phase: PausePhase? = null,
    val mode: com.poyka.ripdpi.data.status.Mode? = null,
    val deadlineWallMillis: Long? = null,
    val remainingMillis: Long? = null,
    val failure: com.poyka.ripdpi.data.runtime.state.PauseFailure? = null,
    val requestFailed: Boolean = false,
)
