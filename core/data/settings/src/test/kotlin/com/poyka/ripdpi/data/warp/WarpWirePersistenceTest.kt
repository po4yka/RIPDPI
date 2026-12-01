package com.poyka.ripdpi.data.warp

import com.google.protobuf.CodedOutputStream
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.backup.settings.appSettingsFromJson
import com.poyka.ripdpi.data.backup.settings.toJson
import com.poyka.ripdpi.data.toJson
import com.poyka.ripdpi.proto.AppSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream

class WarpWirePersistenceTest {
    @Test
    fun `preset backups preserve canonical enable state through JSON and protobuf`() {
        val presets = listOf("off", "random", "quic_imitation", "tls_imitation", "dns_imitation", "custom")
        for (preset in presets) {
            for (enabled in listOf(false, true)) {
                val expected = enabled && preset !in setOf("off", "random")
                val restored =
                    appSettingsFromJson(
                        """
                        {
                          "warpAmneziaWireProfile":"awg-3.1-ranges-v1",
                          "warpAmneziaPreset":"$preset", "warpAmneziaEnabled":$enabled,
                          "warpAmneziaH1":"1", "warpAmneziaH2":"2",
                          "warpAmneziaH3":"3", "warpAmneziaH4":"4",
                          "warpAmneziaI1":"<b 0xaabb>"
                        }
                        """.trimIndent(),
                    )
                val protobuf = AppSettings.parseFrom(restored.toByteArray())
                val roundTrip = appSettingsFromJson(protobuf.toJson())
                val exported =
                    Json.parseToJsonElement(
                        protobuf
                            .toBuilder()
                            .setWarpAmneziaEnabled(enabled)
                            .build()
                            .toJson(),
                    )

                assertEquals("$preset/$enabled", expected, restored.warpAmneziaEnabled)
                assertEquals(expected, protobuf.toWarpSettingsModel().amnezia.enabled)
                assertEquals(expected, roundTrip.warpAmneziaEnabled)
                assertEquals(expected, exported.jsonObject["warpAmneziaEnabled"]?.jsonPrimitive?.boolean ?: false)
                assertEquals(protobuf.toWarpSettingsModel().amnezia, roundTrip.toWarpSettingsModel().amnezia)
            }
        }
    }

    @Test
    fun `untouched disabled settings remain off through JSON backup`() {
        for (stored in listOf(
            AppSettings.getDefaultInstance(),
            AppSettingsSerializer.defaultValue,
            appSettingsFromJson("{}"),
        )) {
            assertEquals(WarpAmneziaPresetOff, stored.toWarpSettingsModel().amneziaPreset)
            val restored = appSettingsFromJson(stored.toJson())
            assertEquals(WarpAmneziaPresetOff, restored.toWarpSettingsModel().amneziaPreset)
            assertEquals(stored.warpAmneziaWireProfile, restored.warpAmneziaWireProfile)
        }
    }

    @Test
    fun `complete disabled custom settings retain their inferred preset across backups`() {
        val restored =
            appSettingsFromJson(
                """
                {
                  "warpAmneziaWireProfile":"awg-3.1-ranges-v1",
                  "warpAmneziaJc":1,"warpAmneziaJmin":10,"warpAmneziaJmax":20,
                  "warpAmneziaH1":"100","warpAmneziaH2":"200",
                  "warpAmneziaH3":"300","warpAmneziaH4":"400"
                }
                """.trimIndent(),
            )
        val roundTrip = appSettingsFromJson(restored.toJson())
        assertEquals(WarpAmneziaPresetCustom, roundTrip.warpAmneziaPreset)
        assertEquals(false, roundTrip.warpAmneziaEnabled)
        assertEquals(1, roundTrip.warpAmneziaJc)
        assertEquals("100", roundTrip.warpAmneziaH1)
    }

    @Test
    fun `range headers and all signature slots survive JSON and protobuf round trips`() {
        val stored =
            AppSettings
                .newBuilder()
                .setWarpAmneziaWireProfile("awg-3.1-ranges-v1")
                .setWarpAmneziaEnabled(true)
                .setWarpAmneziaPreset("custom")
                .setWarpAmneziaH1("100-199")
                .setWarpAmneziaH2("200-299")
                .setWarpAmneziaH3("300-399")
                .setWarpAmneziaH4("400-499")
                .setWarpAmneziaI1("<b 0xf0><r 16><rd 4><rc 4><t>")
                .setWarpAmneziaI2("<b 0x02>")
                .setWarpAmneziaI3("<r 4>")
                .setWarpAmneziaI4("<rd 4>")
                .setWarpAmneziaI5("<rc 4>")
                .build()
        val json = stored.toJson()
        val roundTrip = AppSettings.parseFrom(appSettingsFromJson(json).toByteArray())
        val expected = stored.toWarpSettingsModel().amnezia
        expected.requireSupportedProfile()
        assertEquals(expected, roundTrip.toWarpSettingsModel().amnezia)
        assertEquals(json, appSettingsFromJson(json).toJson())
        assertThrows(IllegalArgumentException::class.java) {
            appSettingsFromJson(json.replace("\"100-199\"", "100"))
        }
    }

    @Test
    fun `old numeric protobuf headers remain unmodified and cannot activate as the new profile`() {
        val output = ByteArrayOutputStream()
        CodedOutputStream.newInstance(output).apply {
            writeBool(148, true)
            writeInt64(152, 100)
            writeInt64(153, 200)
            writeInt64(154, 300)
            writeInt64(155, 400)
            writeString(213, "custom")
            flush()
        }
        val old = AppSettings.parseFrom(output.toByteArray())
        val before = old.toByteArray()
        val settings = old.toWarpSettingsModel().amnezia
        assertEquals("", settings.wireProfile)
        assertThrows(IllegalArgumentException::class.java) { settings.requireSupportedProfile() }
        assertArrayEquals(before, old.toByteArray())
        assertThrows(IllegalArgumentException::class.java) { appSettingsFromJson(old.toJson()) }
    }
}
