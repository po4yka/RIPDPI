package com.poyka.ripdpi.data.database

import com.poyka.ripdpi.data.awg.AwgProfileDao
import com.poyka.ripdpi.data.persistence.AwgCredentialRows
import com.poyka.ripdpi.data.persistence.ProfileRecordAccess
import com.poyka.ripdpi.data.persistence.ProfileSelectionRows
import com.poyka.ripdpi.data.persistence.ProxyGroupRows
import com.poyka.ripdpi.data.persistence.RelayCredentialRows
import com.poyka.ripdpi.data.persistence.RelayProfileRows
import com.poyka.ripdpi.data.persistence.SettingsRows
import com.poyka.ripdpi.data.persistence.WarpCredentialRows
import com.poyka.ripdpi.data.persistence.WarpEndpointRows
import com.poyka.ripdpi.data.persistence.WarpProfileRows
import com.poyka.ripdpi.data.persistence.XrayMetadataRows
import com.poyka.ripdpi.data.persistence.XraySecretRows
import com.poyka.ripdpi.data.rules.ProfileRoutingDao

/** The only synchronous storage surface used by a coordinated profile mutation. */
internal class ProfileRows(
    val records: ProfileRecordAccess,
    val awgProfiles: AwgProfileDao,
    val rules: ProfileRoutingDao,
) {
    val relayProfiles = RelayProfileRows(records)
    val relayCredentials = RelayCredentialRows(records)
    val warpProfiles = WarpProfileRows(records)
    val warpCredentials = WarpCredentialRows(records)
    val warpEndpoints = WarpEndpointRows(records)
    val xrayMetadata = XrayMetadataRows(records)
    val xraySecrets = XraySecretRows(records)
    val awgCredentials = AwgCredentialRows(records)
    val settings = SettingsRows(records)
    val selection = ProfileSelectionRows(records)
    val groups = ProxyGroupRows(records)
}
