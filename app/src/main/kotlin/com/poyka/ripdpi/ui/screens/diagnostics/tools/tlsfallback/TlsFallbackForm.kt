package com.poyka.ripdpi.ui.screens.diagnostics.tools.tlsfallback
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.poyka.ripdpi.service.check.tlsfallback.TlsFallbackNetworkUnavailable
import com.poyka.ripdpi.service.check.tlsfallback.TlsFallbackReport
import com.poyka.ripdpi.service.check.tlsfallback.TlsFallbackRunner
import com.poyka.ripdpi.ui.screens.diagnostics.tools.nodecheck.MaxPortDigits
import com.poyka.ripdpi.ui.screens.diagnostics.tools.nodecheck.NodeAddressCheckTarget
import com.poyka.ripdpi.ui.screens.diagnostics.tools.nodecheck.nodeCheckTarget
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import javax.inject.Inject

internal sealed interface TlsFallbackState {
    data object Idle : TlsFallbackState

    data object Measuring : TlsFallbackState

    data object NetworkUnavailable : TlsFallbackState

    data object Failed : TlsFallbackState

    data class Complete(
        val report: TlsFallbackReport,
    ) : TlsFallbackState
}

internal data class TlsFallbackUiState(
    val address: String = "",
    val port: String = "443",
    val serverName: String = "",
    val fallback: TlsFallbackState = TlsFallbackState.Idle,
) {
    val target: NodeAddressCheckTarget? get() = nodeCheckTarget(address, port, serverName)
}

@HiltViewModel
internal class TlsFallbackViewModel
    @Inject
    constructor(
        runner: TlsFallbackRunner,
    ) : ViewModel() {
        val form = TlsFallbackForm(viewModelScope, runner::measure)
    }

internal class TlsFallbackForm(
    private val scope: CoroutineScope,
    private val measureFallback: suspend (String, Int, String) -> TlsFallbackReport,
) {
    val state = MutableStateFlow(TlsFallbackUiState())
    private var measurement: Job? = null
    private val measurementLock = Mutex()

    fun onAddressChanged(value: String) = editTarget { it.copy(address = value) }

    fun onPortChanged(value: String) = editTarget { it.copy(port = value.filter(Char::isDigit).take(MaxPortDigits)) }

    fun onServerNameChanged(value: String) = editTarget { it.copy(serverName = value) }

    private fun editTarget(change: (TlsFallbackUiState) -> TlsFallbackUiState) {
        measurement?.cancel()
        state.update { change(it).copy(fallback = TlsFallbackState.Idle) }
    }

    fun cancelMeasurement() {
        if (state.value.fallback == TlsFallbackState.Measuring) {
            measurement?.cancel()
            state.update { it.copy(fallback = TlsFallbackState.Idle) }
        }
    }

    fun measure() {
        val (address, port, name) = state.value.target ?: return
        if (state.value.fallback == TlsFallbackState.Measuring) return
        state.update { it.copy(fallback = TlsFallbackState.Measuring) }
        measurement =
            scope.launch {
                val outcome =
                    try {
                        measurementLock.withLock {
                            TlsFallbackState.Complete(measureFallback(address, port, name))
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: TlsFallbackNetworkUnavailable) {
                        TlsFallbackState.NetworkUnavailable
                    } catch (_: IOException) {
                        TlsFallbackState.Failed
                    }
                ensureActive()
                state.update { it.copy(fallback = outcome) }
            }
    }
}
