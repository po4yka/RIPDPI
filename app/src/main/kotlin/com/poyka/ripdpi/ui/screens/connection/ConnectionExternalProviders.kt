package com.poyka.ripdpi.ui.screens.connection

import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.data.profile.ProfileSelectionStore
import com.poyka.ripdpi.data.profile.selector.SelectorSelectionStore
import com.poyka.ripdpi.data.profile.serverNames
import com.poyka.ripdpi.data.profile.xray.VpnProviderKind
import com.poyka.ripdpi.data.runtime.state.AppliedRuntimeConfigurationSource
import com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.store.awg.AwgProfileRepository
import com.poyka.ripdpi.service.runtime.activation.StandaloneAmneziaWgActivator
import com.poyka.ripdpi.ui.screens.xray.XrayNativeProviderSelection
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/** A VPN egress that replaces both Direct and the relay profiles. The name is a product name. */
enum class ConnectionExternalProvider(
    val displayName: String,
) {
    Xray("Xray"),
    AmneziaWg("AmneziaWG"),
}

interface ConnectionExternalProviders {
    suspend fun current(mode: Mode): ConnectionExternalProvider?

    /** The subscription member or AmneziaWG profile in use, or the saved one the next start uses; null for Direct. */
    val activeExit: Flow<ActiveExit?>

    val serverNames: Flow<Map<String, String>>

    /** Turns off every external egress. Returns true when that also stopped the VPN session. */
    suspend fun deactivate(mode: Mode): Boolean
}

internal class DefaultConnectionExternalProviders
    @Inject
    constructor(
        private val profileSelections: ProfileSelectionStore,
        private val xrayNativeSelection: XrayNativeProviderSelection,
        private val amneziaWg: StandaloneAmneziaWgActivator,
        configurations: AppliedRuntimeConfigurationSource,
        settings: AppSettingsRepository,
        selectorSelections: SelectorSelectionStore,
        groups: ProxyGroupRepository,
        awgProfiles: AwgProfileRepository,
    ) : ConnectionExternalProviders {
        override val serverNames: Flow<Map<String, String>> = groups.groups().map { it.serverNames() }

        @OptIn(ExperimentalCoroutinesApi::class)
        private val savedSelection: Flow<SavedExitSelection> =
            combine(
                settings.settings.map { Mode.fromString(it.ripdpiMode.ifEmpty { "vpn" }) }.distinctUntilChanged(),
                profileSelections.observe(),
            ) { mode, selections -> mode to selections }
                .flatMapLatest { (mode, selections) ->
                    val member = selections.selectorGroupId?.let(selectorSelections::selectedProfileId) ?: flowOf(null)
                    member.map { SavedExitSelection(mode, selections, it) }
                }

        override val activeExit: Flow<ActiveExit?> =
            combine(
                configurations.applications,
                savedSelection,
                groups.groups(),
                awgProfiles.observeProfiles(),
                ::exitOf,
            ).distinctUntilChanged()

        override suspend fun current(mode: Mode): ConnectionExternalProvider? {
            if (mode != Mode.VPN) return null
            val selection = profileSelections.snapshot()
            return when {
                selection.xray.kind == VpnProviderKind.Xray -> ConnectionExternalProvider.Xray
                selection.awgProfileId != null -> ConnectionExternalProvider.AmneziaWg
                else -> null
            }
        }

        override suspend fun deactivate(mode: Mode): Boolean {
            if (current(mode) == ConnectionExternalProvider.Xray) {
                xrayNativeSelection.selectNativeMode(ProfileMutationOrigin.ExplicitActivation, mode)
            }
            // Selecting Xray keeps the AmneziaWG pointer, and the pointer takes over once Xray is off.
            if (current(mode) != ConnectionExternalProvider.AmneziaWg) return false
            amneziaWg.deactivateCurrentSelection()
            return true
        }
    }

@Module
@InstallIn(SingletonComponent::class)
internal abstract class ConnectionExternalProvidersModule {
    @Binds
    abstract fun bindConnectionExternalProviders(
        providers: DefaultConnectionExternalProviders,
    ): ConnectionExternalProviders
}
