package com.poyka.ripdpi.ui.screens.diagnostics.tools.nodecheck

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.poyka.ripdpi.service.check.nodecheck.NodeAddressCheckResult
import com.poyka.ripdpi.service.check.nodecheck.NodeAddressCheckRunner
import com.poyka.ripdpi.service.check.nodecheck.canonicalNodeAddress
import com.poyka.ripdpi.service.check.nodecheck.canonicalNodeServerName
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

private const val MaxPort = 65_535
internal const val MaxPortDigits = 5

data class NodeAddressCheckTarget(
    val address: String,
    val port: Int,
    val serverName: String,
)

data class NodeAddressCheckUiState(
    val address: String = "",
    val port: String = "443",
    val serverName: String = "",
    val publicKey: String = "",
    val running: Boolean = false,
    val failed: Boolean = false,
    val result: NodeAddressCheckResult? = null,
) {
    val target: NodeAddressCheckTarget? get() = nodeCheckTarget(address, port, serverName)

    internal fun finished(
        measured: NodeAddressCheckTarget,
        outcome: NodeAddressCheckResult,
    ): NodeAddressCheckUiState = copy(running = false, result = outcome.takeIf { target == measured })
}

internal fun nodeCheckTarget(
    address: String,
    port: String,
    serverName: String,
): NodeAddressCheckTarget? {
    val canonical = canonicalNodeAddress(address)
    val number = port.toIntOrNull()?.takeIf { it in 1..MaxPort }
    val name = canonicalNodeServerName(serverName)
    return if (canonical != null && number != null &&
        name != null
    ) {
        NodeAddressCheckTarget(canonical, number, name)
    } else {
        null
    }
}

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
                val key = nodeOperation { runner.publicKey() }
                mutableState.update { state ->
                    if (state.running || state.publicKey.isNotEmpty()) {
                        state
                    } else {
                        state.copy(publicKey = key.orEmpty(), failed = key == null)
                    }
                }
            }
        }

        fun onAddressChanged(value: String) = mutableState.update { it.copy(address = value, result = null) }

        fun onPortChanged(value: String) =
            mutableState.update { it.copy(port = value.filter(Char::isDigit).take(MaxPortDigits), result = null) }

        fun onServerNameChanged(value: String) = mutableState.update { it.copy(serverName = value, result = null) }

        fun run() {
            val measured = state.value.target ?: return
            if (state.value.running) return
            mutableState.update { it.copy(running = true, result = null, failed = false) }
            viewModelScope.launch {
                val response =
                    nodeOperation {
                        runner.publicKey() to runner.run(measured.address, measured.port, measured.serverName)
                    }
                mutableState.update { state ->
                    if (response == null) {
                        state.copy(running = false, failed = state.target == measured)
                    } else {
                        state.finished(measured, response.second).copy(publicKey = response.first)
                    }
                }
            }
        }
    }

internal suspend fun <T> nodeOperation(operation: suspend () -> T): T? =
    try {
        withContext(Dispatchers.IO) { operation() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
