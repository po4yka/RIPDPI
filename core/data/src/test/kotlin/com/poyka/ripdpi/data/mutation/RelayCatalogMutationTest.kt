package com.poyka.ripdpi.data.mutation

import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupType
import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.data.RelayCredentialRecord
import com.poyka.ripdpi.data.RelayKindChainRelay
import com.poyka.ripdpi.data.RelayKindTrojan
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.Subscription
import com.poyka.ripdpi.data.database.RoomProfileTest
import com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayCatalogMutationTest : RoomProfileTest() {
    @Test
    fun `rename moves the profile and credentials and follows the active selection`() =
        runTest {
            val fixture = fixture()
            val coordinator = fixture.coordinator()
            coordinator.upsertRelay(
                coordinator.captureMutation(ProfileMutationOrigin.SavedEdit),
                RelayProfileRecord("old", RelayKindTrojan, server = "relay.example"),
                RelayCredentialRecord("old", trojanPassword = "fixture-secret"),
                enabled = true,
                select = true,
            )

            coordinator.renameRelay(coordinator.captureMutation(ProfileMutationOrigin.SavedEdit), "old", "new")

            assertNull(fixture.relayProfiles.load("old"))
            assertNull(fixture.relayCredentials.load("old"))
            assertEquals("relay.example", fixture.relayProfiles.load("new")?.server)
            assertEquals("fixture-secret", fixture.relayCredentials.load("new")?.trojanPassword)
            assertEquals("new", fixture.settings.snapshot().relayProfileId)
        }

    @Test
    fun `rename refuses a taken id and delete refuses the active or a chained profile`() =
        runTest {
            val fixture = fixture()
            val coordinator = fixture.coordinator()

            suspend fun save(
                profile: RelayProfileRecord,
                select: Boolean,
            ) = coordinator.upsertRelay(
                coordinator.captureMutation(ProfileMutationOrigin.SavedEdit),
                profile,
                RelayCredentialRecord(profile.id),
                enabled = select,
                select = select,
            )
            save(RelayProfileRecord("hop", RelayKindTrojan, server = "hop.example"), select = false)
            save(RelayProfileRecord("chain", RelayKindChainRelay, chainEntryProfileId = "hop"), select = false)
            save(RelayProfileRecord("active", RelayKindTrojan, server = "active.example"), select = true)

            suspend fun failure(block: suspend () -> Unit) = runCatching { block() }.exceptionOrNull()

            suspend fun edit() = coordinator.captureMutation(ProfileMutationOrigin.ExplicitDeletion)
            assertTrue(failure { coordinator.renameRelay(edit(), "hop", "active") } is RelayProfileIdTakenException)
            assertTrue(failure { coordinator.renameRelay(edit(), "hop", "other") } is RelayProfileInUseException)
            assertTrue(failure { coordinator.deleteRelay(edit(), "hop") } is RelayProfileInUseException)
            assertTrue(failure { coordinator.deleteRelay(edit(), "active") } is RelayProfileInUseException)
            assertEquals("hop.example", fixture.relayProfiles.load("hop")?.server)

            coordinator.deleteRelay(edit(), "chain")
            coordinator.deleteRelay(edit(), "hop")

            assertNull(fixture.relayProfiles.load("chain"))
            assertNull(fixture.relayProfiles.load("hop"))
            assertNull(fixture.relayCredentials.load("hop"))
        }

    @Test
    fun `delete removes an imported server with its own group and refuses a subscription server`() =
        runTest {
            val fixture = fixture()
            val coordinator = fixture.coordinator()

            fun group(
                id: String,
                subscription: Subscription?,
            ) = ProxyGroup(
                id = "group-$id",
                name = id,
                type = if (subscription == null) ProxyGroupType.BASIC else ProxyGroupType.SUBSCRIPTION,
                order = 0,
                isSelector = false,
                subscription = subscription,
                members = listOf(ProxyProfile.Trojan(id, id, "group-$id", "$id.example", 443, password = "fixture")),
            )

            suspend fun save(
                id: String,
                importedGroup: ProxyGroup?,
            ) = coordinator.upsertRelay(
                coordinator.captureMutation(ProfileMutationOrigin.ImportOnly),
                RelayProfileRecord(id, RelayKindTrojan, server = "$id.example"),
                RelayCredentialRecord(id, trojanPassword = "fixture"),
                enabled = false,
                select = false,
                expectedState = ExpectedRelayProfileState(null, null),
                importedGroup = importedGroup,
            )
            fixture.groups.add(group("subscribed", Subscription(link = "https://provider.example/sub")))
            save("imported", group("imported", subscription = null))
            save("subscribed", importedGroup = null)
            coordinator.upsertRelay(
                coordinator.captureMutation(ProfileMutationOrigin.SavedEdit),
                RelayProfileRecord("chain", RelayKindChainRelay, chainEntryProfileId = "imported"),
                RelayCredentialRecord("chain"),
                enabled = false,
                select = false,
            )

            suspend fun delete(id: String) =
                coordinator.deleteRelay(coordinator.captureMutation(ProfileMutationOrigin.ExplicitDeletion), id)

            assertTrue(runCatching { delete("imported") }.exceptionOrNull() is RelayProfileInUseException)
            assertEquals(2, fixture.groups.list().size)
            delete("chain")
            delete("imported")
            val refusal = runCatching { delete("subscribed") }.exceptionOrNull()

            assertNull(fixture.relayProfiles.load("imported"))
            assertNull(fixture.relayCredentials.load("imported"))
            assertTrue(refusal is RelayProfileInUseException)
            assertEquals(listOf("group-subscribed"), fixture.groups.list().map { it.id })
        }
}
