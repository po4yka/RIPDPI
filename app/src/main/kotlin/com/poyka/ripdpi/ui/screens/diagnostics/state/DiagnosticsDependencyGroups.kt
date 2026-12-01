package com.poyka.ripdpi.ui.screens.diagnostics.state

import android.content.Context
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.data.network.NetworkHandoverMonitor
import com.poyka.ripdpi.diagnostics.DiagnosticsActiveConnectionPolicySource
import com.poyka.ripdpi.diagnostics.DiagnosticsDetailLoader
import com.poyka.ripdpi.diagnostics.DiagnosticsRememberedPolicySource
import com.poyka.ripdpi.diagnostics.DiagnosticsResolverActions
import com.poyka.ripdpi.diagnostics.DiagnosticsScanController
import com.poyka.ripdpi.diagnostics.DiagnosticsTimelineSource
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject

class DiagnosticsInteractionDependencies
    @Inject
    constructor(
        val diagnosticsTimelineSource: DiagnosticsTimelineSource,
        val diagnosticsScanController: DiagnosticsScanController,
        val diagnosticsDetailLoader: DiagnosticsDetailLoader,
        val diagnosticsResolverActions: DiagnosticsResolverActions,
    )

class DiagnosticsContextDependencies
    @Inject
    constructor(
        val appSettingsRepository: AppSettingsRepository,
        val rememberedPolicySource: DiagnosticsRememberedPolicySource,
        val activeConnectionPolicySource: DiagnosticsActiveConnectionPolicySource,
        val serviceStateStore: ServiceStateStore,
        val networkFingerprintProvider: NetworkFingerprintProvider,
        val networkHandoverMonitor: NetworkHandoverMonitor,
    )

internal class DiagnosticsFiles
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
    ) {
        val appFilesDir: File
            get() = context.filesDir
    }
