package com.poyka.ripdpi.ui.screens.settings.providers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.SecretString
import com.poyka.ripdpi.data.relay.wstunnel.WsTunnelWorkerTransportProvisioner
import com.poyka.ripdpi.ui.components.foundation.bufferForUiLifecycle
import com.poyka.ripdpi.ui.screens.settings.main.SettingsEffect
import com.poyka.ripdpi.ui.screens.settings.main.SettingsNoticeTone
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class WsTunnelWorkerSettingsViewModel
    @Inject
    constructor(
        private val provisioner: WsTunnelWorkerTransportProvisioner,
    ) : ViewModel() {
        private val mutableEffects =
            MutableSharedFlow<SettingsEffect>(
                extraBufferCapacity = 1,
                onBufferOverflow = BufferOverflow.DROP_OLDEST,
            )

        val effects = mutableEffects.bufferForUiLifecycle(viewModelScope)

        fun save(
            workerUrl: String,
            credentialRef: String,
            bearer: String,
        ) {
            viewModelScope.launch {
                runProvisioningAction(
                    failureTitle = R.string.ws_tunnel_worker_save_failed_title,
                    failureMessage = R.string.ws_tunnel_worker_save_failed_message,
                ) {
                    provisioner.provision(
                        workerUrl = workerUrl,
                        credentialRef = credentialRef,
                        bearer = SecretString(bearer),
                    )
                }
            }
        }

        fun clear() {
            viewModelScope.launch {
                runProvisioningAction(
                    failureTitle = R.string.ws_tunnel_worker_clear_failed_title,
                    failureMessage = R.string.ws_tunnel_worker_clear_failed_message,
                    action = provisioner::clear,
                )
            }
        }

        private suspend fun runProvisioningAction(
            failureTitle: Int,
            failureMessage: Int,
            action: suspend () -> Unit,
        ) {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableEffects.emit(
                    SettingsEffect.Notice(
                        title = failureTitle,
                        message = failureMessage,
                        tone = SettingsNoticeTone.Error,
                    ),
                )
            }
        }
    }
