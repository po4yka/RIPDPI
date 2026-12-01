package com.poyka.ripdpi.data.store.awg

import app.cash.turbine.test
import com.poyka.ripdpi.data.wireguard.AmneziaWgV3Parameters
import com.poyka.ripdpi.data.wireguard.AwgHeaderProtectionKey
import com.poyka.ripdpi.serialization.RipDpiContractJson
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class AwgProfileRepositoryRoomTest : AwgProfileRepositoryRoomFixture() {
    @Test
    fun `save mints an opaque profile id and load round-trips every field`() =
        runRoomTest {
            val id = repository.save(name = "home", request = sampleRequest())

            // The id is opaque and NOT derived from the endpoint (privacy invariant).
            assertTrue("id must use the opaque awg- prefix", id.startsWith("awg-"))
            assertFalse("id must not leak the endpoint host", id.contains("vpn.example.com"))
            assertFalse("id must not leak the endpoint port", id.contains("51820"))

            val loaded = repository.load(id)!!
            assertEquals("home", loaded.name)
            assertEquals(id, loaded.id)
            // The loaded request is stamped with the stable row id as its profileId.
            assertEquals(id, loaded.request.profileId)
            assertEquals("vpn.example.com", loaded.request.endpointHost)
            assertEquals(51820, loaded.request.endpointPort)
            assertEquals("privkey==", loaded.request.privateKey)
            assertEquals("psk==", loaded.request.presharedKey)
            assertEquals("10.8.0.2/32", loaded.request.interfaceAddressV4)
            assertEquals(1280, loaded.request.mtu)
            assertEquals(25, loaded.request.persistentKeepalive)
            assertEquals(4, loaded.request.obfuscation.jc)
            assertEquals(70, loaded.request.obfuscation.jmax)
            assertEquals("1000000001", loaded.request.obfuscation.h1)
            assertEquals("<b 0xdeadbeef>", loaded.request.obfuscation.i1)
        }

    @Test
    fun `numeric header rows are quarantined without stopping valid profile observations or erasing keys`() =
        runRoomTest {
            val oldId = repository.save("old contract", sampleRequest())
            val original = requireNotNull(dao.getProfile(oldId))
            val oldBlob =
                original.requestJson
                    .replace("\"wireProfile\":\"awg-3.1-ranges-v1\",", "")
                    .replace(Regex("\"h([1-4])\":\"([0-9]+)\""), "\"h$1\":$2")
            val oldRow = original.copy(requestJson = oldBlob)
            dao.upsertProfile(oldRow)
            assertNull(repository.load(oldId))
            repository.observeProfiles().test {
                assertTrue(awaitItem().isEmpty())
                val validId = repository.save("current contract", sampleRequest())
                assertEquals(listOf(validId), awaitItem().map { it.id })
                assertEquals(oldRow, dao.getProfile(oldId))
                assertEquals("privkey==", credentialStore.load(oldId)?.privateKey)
                assertEquals("psk==", credentialStore.load(oldId)?.presharedKey)
                repository.save("reimported", sampleRequest(), existingId = oldId)
                assertEquals(setOf(oldId, validId), awaitItem().map { it.id }.toSet())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `re-saving under the existing id reuses the row and keeps a stable id`() =
        runRoomTest {
            val id = repository.save(name = "home", request = sampleRequest())

            val reusedId =
                repository.save(
                    name = "home renamed",
                    request = sampleRequest().copy(endpointPort = 4443),
                    existingId = id,
                )

            assertEquals("re-save must reuse the same stable id", id, reusedId)
            val all = repository.observeProfiles().first()
            assertEquals("re-save must update in place, not duplicate", 1, all.size)
            assertEquals("home renamed", all[0].name)
            assertEquals(4443, all[0].request.endpointPort)
            // The re-loaded request still carries the stable id as profileId.
            assertEquals(id, all[0].request.profileId)
        }

    @Test
    fun `failed credential update restores the previous profile snapshot`() =
        runRoomTest {
            val id = repository.save(name = "home", request = sampleRequest())
            fixture.failWrite("awg_credentials")

            val error =
                runCatching {
                    repository.save(
                        name = "changed",
                        request = sampleRequest().copy(privateKey = "changed-private-key", endpointPort = 4443),
                        existingId = id,
                    )
                }.exceptionOrNull()

            fixture.clearFaults()
            assertNotNull(error)
            val restored = repository.load(id)!!
            assertEquals("home", restored.name)
            assertEquals(51820, restored.request.endpointPort)
            assertEquals("privkey==", restored.request.privateKey)
        }

    @Test
    fun `failed Room update restores the previous profile snapshot`() =
        runRoomTest {
            val id = repository.save(name = "home", request = sampleRequest())
            failAwgWrites()

            val error =
                runCatching {
                    repository.save(
                        name = "changed",
                        request = sampleRequest().copy(privateKey = "changed-private-key", endpointPort = 4443),
                        existingId = id,
                    )
                }.exceptionOrNull()

            allowAwgWrites()
            assertNotNull(error)
            val restored = repository.load(id)!!
            assertEquals("home", restored.name)
            assertEquals(51820, restored.request.endpointPort)
            assertEquals("privkey==", restored.request.privateKey)
        }

    @Test
    fun `the persisted blob never pins a specific activation id`() =
        runRoomTest {
            val id = repository.save(name = "home", request = sampleRequest(profileId = "awg-should-be-blanked"))

            val row = dao.getProfile(id)!!
            // The stored JSON blanks profileId; the row id is the single source of truth.
            assertFalse(
                "the serialized blob must blank profileId",
                row.requestJson.contains("awg-should-be-blanked"),
            )
            assertEquals(id, repository.load(id)!!.request.profileId)
        }

    @Test
    fun `the persisted blob holds no private or preshared key material and load re-injects it`() =
        runRoomTest {
            val id = repository.save(name = "home", request = sampleRequest())

            // The Room blob must contain NO secret material -- it lives encrypted elsewhere.
            val row = dao.getProfile(id)!!
            assertFalse("the blob must not persist the private key", row.requestJson.contains("privkey=="))
            assertFalse("the blob must not persist the preshared key", row.requestJson.contains("psk=="))

            // The secrets are sealed in the credential store, keyed by the stable id.
            assertEquals("privkey==", credentialStore.load(id)?.privateKey)
            assertEquals("psk==", credentialStore.load(id)?.presharedKey)

            // load() re-injects the secrets so the round-tripped request equals the original.
            val loaded = repository.load(id)!!
            assertEquals(sampleRequest().copy(profileId = id), loaded.request)
        }

    @Test
    fun `delete removes the encrypted secrets alongside the row`() =
        runRoomTest {
            val id = repository.save(name = "home", request = sampleRequest())
            assertNotNull(credentialStore.load(id))

            repository.delete(id)

            assertNull("delete must also clear the sealed secrets", credentialStore.load(id))
        }

    @Test
    fun `deleteAll removes every persisted profile row`() =
        runRoomTest {
            repository.save(name = "home", request = sampleRequest())
            repository.save(name = "work", request = sampleRequest().copy(endpointPort = 443))

            dao.deleteAll()

            assertTrue(repository.observeProfiles().first().isEmpty())
        }

    @Test
    fun `a stored blob with an unknown extra key decodes without throwing`() =
        runRoomTest {
            val id = repository.save(name = "home", request = sampleRequest())

            // Simulate a row written by a FUTURE app version carrying an additive field.
            val row = dao.getProfile(id)!!
            val forwardCompatJson =
                row.requestJson.replaceFirst("{", """{"unknownFutureField":"surprise",""")
            dao.upsertProfile(row.copy(requestJson = forwardCompatJson))

            // Decode must tolerate the unknown key instead of throwing into a silent Failed.
            val loaded = repository.load(id)
            assertNotNull("forward-compatible decode must not throw", loaded)
            assertEquals("vpn.example.com", loaded!!.request.endpointHost)
            // Secrets are still re-injected from the credential store on the rehydrated row.
            assertEquals("privkey==", loaded.request.privateKey)
        }

    @Test
    fun `unknown wire fields quarantine profiles without changing their rows or secrets`() =
        runRoomTest {
            val request =
                sampleRequest().let {
                    it.copy(
                        obfuscation =
                            it.obfuscation.copy(
                                s1 = 12,
                                s2 = 12,
                                s3 = 12,
                                s4 = 12,
                                v3 =
                                    AmneziaWgV3Parameters(
                                        headerProtectionKey =
                                            AwgHeaderProtectionKey("AwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwM="),
                                    ),
                            ),
                    )
                }
            for (nested in listOf(false, true)) {
                val id = repository.save("unsupported wire field", request)
                val original = requireNotNull(dao.getProfile(id))
                val secrets = requireNotNull(credentialStore.load(id))
                val root = RipDpiContractJson.parseToJsonElement(original.requestJson).jsonObject
                val obfuscation = root.getValue("obfuscation").jsonObject
                val unknown = mapOf("unknownWireField" to JsonPrimitive(true))
                val unsupported =
                    if (nested) {
                        JsonObject(obfuscation + ("v3" to JsonObject(obfuscation.getValue("v3").jsonObject + unknown)))
                    } else {
                        JsonObject(obfuscation + unknown)
                    }
                val row = original.copy(requestJson = JsonObject(root + ("obfuscation" to unsupported)).toString())
                dao.upsertProfile(row)

                assertNull(repository.load(id))
                assertTrue(repository.observeProfiles().first().isEmpty())
                assertEquals(row, dao.getProfile(id))
                assertEquals(secrets, credentialStore.load(id))
            }
        }

    @Test
    fun `observeProfiles emits on save and delete`() =
        runRoomTest {
            repository.observeProfiles().test {
                assertEquals(emptyList<String>(), awaitItem().map { it.name })

                val id = repository.save(name = "first", request = sampleRequest())
                assertEquals(listOf("first"), awaitItem().map { it.name })

                repository.delete(id)
                assertEquals(emptyList<String>(), awaitItem().map { it.name })

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `delete of an unknown id is a no-op`() =
        runRoomTest {
            repository.delete("awg-does-not-exist")
            assertNull(repository.load("awg-does-not-exist"))
        }

    @Test
    fun `an AmneziaVPN 5x profile keeps its header protection key out of the Room blob`() =
        runRoomTest {
            val key = "AwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwM="
            val request =
                sampleRequest().copy(
                    obfuscation =
                        sampleRequest().obfuscation.copy(
                            s1 = 12,
                            s2 = 12,
                            s3 = 12,
                            s4 = 12,
                            v3 =
                                AmneziaWgV3Parameters(
                                    headerProtectionKey = AwgHeaderProtectionKey(key),
                                    contentPaddingAddition = "10-100",
                                    rekeyAfterTime = "100-120",
                                    rekeyTimeout = "3-7",
                                    rejectAfterTime = "150-180",
                                    keepaliveTimeout = "5-15",
                                    maxHandshakeAttempts = "15-20",
                                    randomTrailers = true,
                                    disableCookies = true,
                                ),
                        ),
                )

            val id = repository.save(name = "amnezia5", request = request)

            val row = dao.getProfile(id)!!
            assertFalse("the blob must not persist the header protection key", row.requestJson.contains(key))
            assertFalse(row.requestJson.contains("AwMDAwMD"))
            val loaded = repository.load(id)!!.request
            assertEquals(key, loaded.obfuscation.v3.headerProtectionKey.value)
            assertEquals(request.copy(profileId = id), loaded)
        }
}
