package com.poyka.ripdpi.data.store

import com.poyka.ripdpi.data.RelayCredentialRecord
import com.poyka.ripdpi.data.RelayKindTrojan
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.database.RoomProfileTest
import com.poyka.ripdpi.data.database.corruptCredential
import com.poyka.ripdpi.data.mutation.ExpectedRelayProfileState
import com.poyka.ripdpi.data.profile.WarpCredentials
import com.poyka.ripdpi.data.profile.WarpProfile
import com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin
import com.poyka.ripdpi.data.warp.WarpScannerModeAutomatic
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A sealed credential that no longer decrypts must never block the write that replaces it. */
@RunWith(RobolectricTestRunner::class)
class UnreadableCredentialReplacementTest : RoomProfileTest() {
    @Test
    fun `relay editor save replaces credentials that can no longer be decrypted`() =
        runTest {
            val fixture = fixture()
            val coordinator = fixture.coordinator()
            val profile = RelayProfileRecord(id = "relay-lost-key", kind = RelayKindTrojan, server = "relay.example")
            fixture.relayProfiles.save(profile)
            fixture.corruptCredential("relay_credentials", profile.id)
            val replacement = RelayCredentialRecord(profileId = profile.id, trojanPassword = "re-entered-fixture")
            val base = fixture.settings.snapshot()

            coordinator.upsertRelayEdit(
                coordinator.captureMutation(ProfileMutationOrigin.SavedEdit),
                profile = profile,
                credentials = replacement,
                enabled = true,
                settingsBaseImage = base,
                settingsAfterImage = base,
                // The editor opened the unreadable secret as empty.
                expectedState = ExpectedRelayProfileState(profile, null),
            )

            assertEquals(replacement, fixture.relayCredentials.load(profile.id))
        }

    @Test
    fun `warp upsert replaces credentials that can no longer be decrypted`() =
        runTest {
            val fixture = fixture()
            val coordinator = fixture.coordinator()
            val profile = WarpProfile(id = "warp-lost-key", displayName = "Warp")
            fixture.initialize()
            fixture.corruptCredential("warp_credentials", profile.id)
            val replacement =
                WarpCredentials(profileId = profile.id, deviceId = "device", accessToken = "re-enrolled-fixture")

            coordinator.upsertWarp(
                coordinator.captureMutation(ProfileMutationOrigin.SavedEdit),
                profile,
                replacement,
                emptyList(),
                false,
                WarpScannerModeAutomatic,
            )

            assertEquals(replacement, fixture.warpCredentials.load(profile.id))
        }
}
