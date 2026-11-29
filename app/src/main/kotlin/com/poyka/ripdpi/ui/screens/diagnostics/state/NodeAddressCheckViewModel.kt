package com.poyka.ripdpi.ui.screens.diagnostics.state

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.poyka.ripdpi.services.nodecheck.NodeAddressCheckResult
import com.poyka.ripdpi.services.nodecheck.NodeAddressCheckRunner
import com.poyka.ripdpi.services.nodecheck.canonicalNodeAddress
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

private const val MaxPort = 65_535
private const val MaxPortDigits = 5

data class NodeAddressCheckUiState(
    val address: String = "",
    val port: String = "443",
    val publicKey: String = "",
    val running: Boolean = false,
    val result: NodeAddressCheckResult? = null,
) {
    /** The address in the bundle's form and the port, or null while either is not a valid operator entry. */
    val target: Pair<String, Int>?
        get() {
            val canonical = canonicalNodeAddress(address) ?: return null
            val number = port.toIntOrNull()?.takeIf { it in 1..MaxPort } ?: return null
            return canonical to number
        }
}

/** Operator-run check: nothing here starts on its own, and nothing is stored or uploaded. */
@HiltViewModel
class NodeAddressCheckViewModel
    @Inject
    constructor(
        private val runner: NodeAddressCheckRunner,
    ) : ViewModel() {
        private val mutableState = MutableStateFlow(NodeAddressCheckUiState())
        val state: StateFlow<NodeAddressCheckUiState> = mutableState.asStateFlow()

        init {
            viewModelScope.launch {
                val key = withContext(Dispatchers.IO) { runner.publicKey() }
                mutableState.update { it.copy(publicKey = key) }
            }
        }

        fun onAddressChanged(value: String) = mutableState.update { it.copy(address = value, result = null) }

        fun onPortChanged(value: String) =
            mutableState.update { it.copy(port = value.filter(Char::isDigit).take(MaxPortDigits), result = null) }

        fun run() {
            val (address, port) = state.value.target ?: return
            if (state.value.running) return
            mutableState.update { it.copy(running = true, result = null) }
            viewModelScope.launch {
                val result = runner.run(address, port)
                mutableState.update { it.copy(running = false, result = result) }
            }
        }
    }
