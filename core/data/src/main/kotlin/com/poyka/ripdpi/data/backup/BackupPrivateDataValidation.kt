package com.poyka.ripdpi.data.backup

import com.poyka.ripdpi.data.profile.xray.XrayProviderSelectionRecord

internal fun BackupPrivateDataV1.validateBackupPrivateData() {
    val relayIds = relayProfiles.mapTo(mutableSetOf()) { it.id }
    require(relayIds.size == relayProfiles.size) { "Duplicate Relay profile id" }
    require(relayCredentials.all { it.profileId in relayIds }) {
        "Relay credential references a missing profile"
    }

    val warpIds = warpProfiles.mapTo(mutableSetOf()) { it.id }
    require(warpIds.size == warpProfiles.size) { "Duplicate WARP profile id" }
    require(warpCredentials.all { it.profileId in warpIds }) { "WARP credential references a missing profile" }
    require(warpActiveProfileId == null || warpActiveProfileId in warpIds) { "Active WARP profile is missing" }

    val awgIds = awgProfiles.mapTo(mutableSetOf()) { it.id }
    require(awgIds.size == awgProfiles.size) { "Duplicate AWG profile id" }

    val xrayIds = xrayMetadata.mapTo(mutableSetOf()) { it.profileId }
    require(xrayIds.size == xrayMetadata.size) { "Duplicate Xray profile id" }
    val secretsById = xraySecrets.associateBy { it.profileId }
    require(secretsById.size == xraySecrets.size) { "Duplicate Xray secret id" }
    require(secretsById.keys == xrayIds) { "Xray profile pair is incomplete" }
    require(xrayMetadata.all { it.revision.isNotBlank() && it.revision == secretsById[it.profileId]?.revision }) {
        "Xray profile revisions do not match"
    }
    require(
        xraySelection.providerKind in
            setOf(XrayProviderSelectionRecord.ProviderKindNative, XrayProviderSelectionRecord.ProviderKindXray),
    ) { "Unknown selected VPN provider" }
    require(
        xraySelection.providerKind != XrayProviderSelectionRecord.ProviderKindXray ||
            xraySelection.activeProfileId in xrayIds,
    ) { "Selected Xray profile is missing" }
}
