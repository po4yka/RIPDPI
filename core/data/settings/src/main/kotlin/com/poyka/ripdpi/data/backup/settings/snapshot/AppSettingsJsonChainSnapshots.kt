package com.poyka.ripdpi.data.backup.settings.snapshot

import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.strategy.ActivationFilterModel
import com.poyka.ripdpi.data.strategy.StrategyIpv6ExtensionProfileNone
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable

@Serializable
internal data class AppSettingsTcpChainSnapshot(
    val kind: String,
    val marker: String,
    val midhostMarker: String? = null,
    val fakeHostTemplate: String? = null,
    val overlapSize: Int? = null,
    val fakeMode: String? = null,
    val fragmentCount: Int = 0,
    val minFragmentSize: Int = 0,
    val maxFragmentSize: Int = 0,
    val activationFilter: ActivationFilterModel = ActivationFilterModel(),
    val ipv6ExtensionProfile: String = StrategyIpv6ExtensionProfileNone,
    val tcpFlagsSet: String? = null,
    val tcpFlagsUnset: String? = null,
    val tcpFlagsOrigSet: String? = null,
    val tcpFlagsOrigUnset: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val randomFakeHost: Boolean = false,
)

@Serializable
internal data class AppSettingsUdpChainSnapshot(
    val kind: String,
    val count: Int,
    val splitBytes: Int = 0,
    val activationFilter: ActivationFilterModel = ActivationFilterModel(),
    val ipv6ExtensionProfile: String = StrategyIpv6ExtensionProfileNone,
)

@Serializable
internal data class AppSettingsChainSnapshot(
    val tcpChainSteps: List<AppSettingsTcpChainSnapshot> = emptyList(),
    val udpChainSteps: List<AppSettingsUdpChainSnapshot> = emptyList(),
)
