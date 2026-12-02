package com.poyka.ripdpi.ui.screens.connection.state

import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.RelayPresetCatalog
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.network.NativeNetworkSnapshotProvider
import com.poyka.ripdpi.data.runtime.AppCoroutineDispatchers
import com.poyka.ripdpi.data.runtime.ApplicationScope
import com.poyka.ripdpi.data.runtime.evidence.LatestDirectModeOutcomeStore
import com.poyka.ripdpi.security.MasqueClientCredentialImporter
import com.poyka.ripdpi.service.lifecycle.controller.ServiceController
import com.poyka.ripdpi.service.relay.config.MasquePrivacyPassAvailability
import com.poyka.ripdpi.service.runtime.activation.NaiveProxyProfileCheck
import com.poyka.ripdpi.ui.feature.connection.xray.ConnectionExternalProviders
import com.poyka.ripdpi.ui.feature.connection.xray.XrayNativeProviderSelection
import kotlinx.coroutines.CoroutineScope
import javax.inject.Inject

class ConnectionViewModelDependencies
    @Inject
    internal constructor(
        val appSettingsRepository: AppSettingsRepository,
        val relayArtifacts: ConnectionRelayArtifactRepository,
        val relayPresetCatalog: RelayPresetCatalog,
        val networkSnapshotProvider: NativeNetworkSnapshotProvider,
        val serviceStateStore: ServiceStateStore,
        val serviceController: ServiceController,
        val reconnectCoordinator: com.poyka.ripdpi.service.runtime.coordinator.RunningServiceReconnect,
        val latestDirectModeOutcomeStore: LatestDirectModeOutcomeStore,
        val capabilityObserver: ConnectionCapabilityObserver,
        val dispatchers: AppCoroutineDispatchers,
        internal val editorDraftStore: ConnectionEditorDraftStore,
        val xrayNativeProviderSelection: XrayNativeProviderSelection,
        internal val externalProviders: ConnectionExternalProviders,
        // A reconnect outlives this screen: cancelling it midway would leave the service stopped.
        @param:ApplicationScope val applicationScope: CoroutineScope,
    )

class ConnectionImportDependencies
    @Inject
    constructor(
        val masqueClientCredentialImporter: MasqueClientCredentialImporter,
        val masquePrivacyPassAvailability: MasquePrivacyPassAvailability,
        val naiveProxyProfileCheck: NaiveProxyProfileCheck,
    )
