package com.poyka.ripdpi.ui.screens.diagnostics.state.tools

import com.poyka.ripdpi.R
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.service.check.acceptance.RemoteDeviceAcceptanceGate
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsEffect
import kotlinx.coroutines.CoroutineScope
import javax.inject.Inject

internal class DiagnosticsRemoteDeviceAcceptance
    @Inject
    constructor(
        private val gate: RemoteDeviceAcceptanceGate,
        private val stringResolver: StringResolver,
    ) {
        val report = gate.report

        fun start(scope: CoroutineScope) = gate.start(scope)

        fun share(emit: (DiagnosticsEffect) -> Boolean) {
            emit(shareEffect())
        }

        private fun shareEffect(): DiagnosticsEffect =
            DiagnosticsEffect.ShareTextRequested(
                title = stringResolver.getString(R.string.diagnostics_device_gate_title),
                body = gate.renderRedactedReport(),
            )
    }
