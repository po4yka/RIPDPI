package com.poyka.ripdpi.ui.screens.status

import com.poyka.ripdpi.platform.AppClock
import com.poyka.ripdpi.platform.SystemAppClock
import com.poyka.ripdpi.ui.feature.home.MainEffect
import com.poyka.ripdpi.ui.feature.home.MainUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

internal class MainMutationRunner(
    private val scope: CoroutineScope,
    private val effects: MutableSharedFlow<MainEffect>,
    val clock: AppClock = SystemAppClock,
    val currentUiState: () -> MainUiState,
) {
    fun launch(block: suspend MainMutationRunner.() -> Unit): Job = scope.launch { block() }

    fun trySend(effect: MainEffect) {
        effects.tryEmit(effect)
    }

    suspend fun emit(effect: MainEffect) {
        effects.emit(effect)
    }
}
