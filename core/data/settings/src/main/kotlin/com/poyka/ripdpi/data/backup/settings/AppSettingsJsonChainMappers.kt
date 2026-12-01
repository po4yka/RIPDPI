package com.poyka.ripdpi.data.backup.settings

import com.poyka.ripdpi.data.backup.settings.snapshot.AppSettingsChainSnapshot
import com.poyka.ripdpi.data.backup.settings.snapshot.AppSettingsSnapshot
import com.poyka.ripdpi.data.backup.settings.snapshot.AppSettingsTcpChainSnapshot
import com.poyka.ripdpi.data.backup.settings.snapshot.AppSettingsUdpChainSnapshot
import com.poyka.ripdpi.data.strategy.ActivationFilterModel
import com.poyka.ripdpi.data.strategy.SeqOverlapFakeModeProfile
import com.poyka.ripdpi.data.strategy.TcpChainStepKind
import com.poyka.ripdpi.data.strategy.normalizeActivationFilter
import com.poyka.ripdpi.data.strategy.normalizeStrategyIpv6ExtensionProfile
import com.poyka.ripdpi.data.strategy.normalizeTcpFlagMask
import com.poyka.ripdpi.data.strategy.toModel
import com.poyka.ripdpi.data.strategy.toProto
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.proto.StrategyTcpStep
import com.poyka.ripdpi.proto.StrategyUdpStep

internal fun AppSettings.toTcpChainSnapshots(): List<AppSettingsTcpChainSnapshot> =
    tcpChainStepsList.map {
        AppSettingsTcpChainSnapshot(
            kind = it.kind,
            marker = it.marker,
            midhostMarker = it.midhostMarker.takeIf(String::isNotBlank),
            fakeHostTemplate = it.fakeHostTemplate.takeIf(String::isNotBlank),
            randomFakeHost = TcpChainStepKind.fromWireName(it.kind) == TcpChainStepKind.HostFake && it.randomFakeHost,
            overlapSize = it.overlapSize.takeIf { value -> value > 0 },
            fakeMode =
                it.fakeMode.takeIf { value ->
                    value.isNotBlank() && value != SeqOverlapFakeModeProfile
                },
            fragmentCount = it.fragmentCount,
            minFragmentSize = it.minFragmentSize,
            maxFragmentSize = it.maxFragmentSize,
            activationFilter = if (it.hasActivationFilter()) it.activationFilter.toModel() else ActivationFilterModel(),
            ipv6ExtensionProfile = normalizeStrategyIpv6ExtensionProfile(it.ipv6ExtensionProfile),
            tcpFlagsSet = it.tcpFlagsSet.takeIf(String::isNotBlank),
            tcpFlagsUnset = it.tcpFlagsUnset.takeIf(String::isNotBlank),
            tcpFlagsOrigSet = it.tcpFlagsOrigSet.takeIf(String::isNotBlank),
            tcpFlagsOrigUnset = it.tcpFlagsOrigUnset.takeIf(String::isNotBlank),
        )
    }

internal fun AppSettings.toUdpChainSnapshots(): List<AppSettingsUdpChainSnapshot> =
    udpChainStepsList.map {
        AppSettingsUdpChainSnapshot(
            kind = it.kind,
            count = it.count,
            splitBytes = it.splitBytes,
            activationFilter = if (it.hasActivationFilter()) it.activationFilter.toModel() else ActivationFilterModel(),
            ipv6ExtensionProfile = normalizeStrategyIpv6ExtensionProfile(it.ipv6ExtensionProfile),
        )
    }

internal fun AppSettingsSnapshot.withChainSnapshot(settings: AppSettings): AppSettingsSnapshot =
    copy(
        chains =
            AppSettingsChainSnapshot(
                tcpChainSteps = settings.toTcpChainSnapshots(),
                udpChainSteps = settings.toUdpChainSnapshots(),
            ),
    )

internal fun AppSettings.Builder.applyChainSnapshots(snapshot: AppSettingsSnapshot): AppSettings.Builder =
    also { builder ->
        builder.clearTcpChainSteps().clearUdpChainSteps()
        snapshot.chains.tcpChainSteps.forEach { step -> builder.addTcpChainStepSnapshot(step) }
        snapshot.chains.udpChainSteps.forEach { step -> builder.addUdpChainStepSnapshot(step) }
    }

private fun AppSettings.Builder.addTcpChainStepSnapshot(step: AppSettingsTcpChainSnapshot) {
    addTcpChainSteps(
        StrategyTcpStep
            .newBuilder()
            .setKind(step.kind)
            .setMarker(step.marker)
            .setMidhostMarker(step.midhostMarker.orEmpty())
            .setFakeHostTemplate(step.fakeHostTemplate.orEmpty())
            .setRandomFakeHost(
                TcpChainStepKind.fromWireName(step.kind) == TcpChainStepKind.HostFake && step.randomFakeHost,
            ).setOverlapSize(step.overlapSize ?: 0)
            .setFakeMode(step.fakeMode.orEmpty())
            .setFragmentCount(step.fragmentCount)
            .setMinFragmentSize(step.minFragmentSize)
            .setMaxFragmentSize(step.maxFragmentSize)
            .setIpv6ExtensionProfile(normalizeStrategyIpv6ExtensionProfile(step.ipv6ExtensionProfile))
            // normalizeTcpFlagMask rejects an unknown flag, so a bad backup fails before it is stored.
            .setTcpFlagsSet(normalizeTcpFlagMask(step.tcpFlagsSet.orEmpty()))
            .setTcpFlagsUnset(normalizeTcpFlagMask(step.tcpFlagsUnset.orEmpty()))
            .setTcpFlagsOrigSet(normalizeTcpFlagMask(step.tcpFlagsOrigSet.orEmpty()))
            .setTcpFlagsOrigUnset(normalizeTcpFlagMask(step.tcpFlagsOrigUnset.orEmpty()))
            .apply {
                val normalizedFilter = normalizeActivationFilter(step.activationFilter)
                if (!normalizedFilter.isEmpty) {
                    setActivationFilter(normalizedFilter.toProto())
                }
            }.build(),
    )
}

private fun AppSettings.Builder.addUdpChainStepSnapshot(step: AppSettingsUdpChainSnapshot) {
    addUdpChainSteps(
        StrategyUdpStep
            .newBuilder()
            .setKind(step.kind)
            .setCount(step.count)
            .setSplitBytes(step.splitBytes)
            .setIpv6ExtensionProfile(normalizeStrategyIpv6ExtensionProfile(step.ipv6ExtensionProfile))
            .apply {
                val normalizedFilter = normalizeActivationFilter(step.activationFilter)
                if (!normalizedFilter.isEmpty) {
                    setActivationFilter(normalizedFilter.toProto())
                }
            }.build(),
    )
}
