package com.poyka.ripdpi.data.support

import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.proto.AppSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportSettingsApplyUseCaseTest {
    @Test
    fun `package codec rejects unsupported schema`() {
        val result =
            SupportSettingsPackageCodec.decode(
                """{"schema":2,"operations":[{"op":"set","path":"settings.app_theme","value":"dark"}]}""",
            )

        assertEquals(SupportSettingsPackageDecodeResult.Error.UnsupportedSchema, result)
    }

    @Test
    fun `preview reports primitive changes without mutating settings`() {
        val useCase = SupportSettingsApplyUseCase(FakeAppSettingsRepository())
        val pkg =
            SupportSettingsPackage(
                title = "Support fix",
                operations =
                    listOf(
                        SupportSettingsOperation("set", "settings.app_theme", JsonPrimitive("dark")),
                        SupportSettingsOperation("set", "settings.proxy_port", JsonPrimitive(1080)),
                        SupportSettingsOperation("set", "settings.tcp_fast_open", JsonPrimitive(true)),
                    ),
            )

        val result = useCase.preview(AppSettings.getDefaultInstance(), pkg)

        val preview = (result as SupportSettingsPreviewResult.Ready).preview
        assertEquals("Support fix", preview.title)
        assertEquals(
            listOf(
                "settings.app_theme",
                "settings.proxy_port",
                "settings.tcp_fast_open",
            ),
            preview.changes.map {
                it.path
            },
        )
        assertFalse(preview.hasSensitiveChanges)
    }

    @Test
    fun `apply stages all operations before replacing repository settings`() =
        runTest {
            val repository = FakeAppSettingsRepository()
            val useCase = SupportSettingsApplyUseCase(repository)
            val packageJson =
                """
                {
                  "schema": 1,
                  "operations": [
                    {"op": "set", "path": "settings.app_theme", "value": "dark"},
                    {"op": "set", "path": "settings.proxy_port", "value": 1080},
                    {"op": "set", "path": "settings.tcp_fast_open", "value": true}
                  ]
                }
                """.trimIndent()

            val result = useCase.apply(packageJson)

            assertTrue(result is SupportSettingsApplyResult.Success)
            assertEquals("dark", repository.snapshot().appTheme)
            assertEquals(1080, repository.snapshot().proxyPort)
            assertTrue(repository.snapshot().tcpFastOpen)
        }

    @Test
    fun `invalid operation aborts without replacing settings`() =
        runTest {
            val initial = AppSettings.newBuilder().setAppTheme("light").build()
            val repository = FakeAppSettingsRepository(initial)
            val useCase = SupportSettingsApplyUseCase(repository)
            val packageJson =
                """
                {
                  "schema": 1,
                  "operations": [
                    {"op": "set", "path": "settings.app_theme", "value": "dark"},
                    {"op": "set", "path": "settings.not_real", "value": true}
                  ]
                }
                """.trimIndent()

            val result = useCase.apply(packageJson)

            assertTrue(result is SupportSettingsApplyResult.Invalid)
            assertEquals("light", repository.snapshot().appTheme)
        }

    @Test
    fun `apply preserves changes committed before its atomic update`() =
        runTest {
            val repository =
                FakeAppSettingsRepository().apply {
                    beforeWrite = { setProxyPort(8080).setAppTheme("light") }
                }
            val result =
                SupportSettingsApplyUseCase(repository).apply(
                    """{"schema":1,"operations":[{"op":"set","path":"settings.app_theme","value":"dark"}]}""",
                ) as SupportSettingsApplyResult.Success

            assertEquals(8080, repository.snapshot().proxyPort)
            assertEquals("light", result.changes.single().previous)
            assertEquals("dark", repository.snapshot().appTheme)
        }

    @Test
    fun `each protected or unsupported operation is rejected atomically`() =
        runTest {
            val original =
                AppSettings
                    .newBuilder()
                    .setProxyAllowLan(false)
                    .setAppTheme("light")
                    .build()
            val repository = FakeAppSettingsRepository(original)
            val useCase = SupportSettingsApplyUseCase(repository)
            val operations =
                listOf(
                    "backup_pin" to JsonPrimitive("").toString(),
                    "biometric_enabled" to "false",
                    "encrypted_dns_tls_roots_pem" to JsonPrimitive("").toString(),
                    "field_report_enabled" to "true",
                    "root_mode_authorized" to "true",
                    "detection_diagnostic_tls_keylog_path" to JsonPrimitive("").toString(),
                    "encrypted_dns_bootstrap_ips" to "[]",
                    "tcp_chain_steps" to "[]",
                    "proxy_allow_lan" to "true",
                )
            operations.forEach { (path, value) ->
                val packageJson =
                    """
                    {
                      "schema": 1,
                      "operations": [
                        {"op": "set", "path": "settings.app_theme", "value": "dark"},
                        {"op": "set", "path": "settings.$path", "value": $value}
                      ]
                    }
                    """.trimIndent()

                assertTrue(path, useCase.preview(packageJson) is SupportSettingsPreviewResult.Invalid)
                assertTrue(path, useCase.apply(packageJson) is SupportSettingsApplyResult.Invalid)
                assertEquals(path, original, repository.snapshot())
            }
        }

    @Test
    fun `support can disable LAN access and preview hides an unrecognized stored theme`() =
        runTest {
            val original =
                AppSettings
                    .newBuilder()
                    .setProxyAllowLan(true)
                    .setAppTheme("private-fixture")
                    .build()
            val repository = FakeAppSettingsRepository(original)
            val useCase = SupportSettingsApplyUseCase(repository)
            val packageJson =
                """
                {
                  "schema": 1,
                  "operations": [
                    {"op": "set", "path": "settings.app_theme", "value": "system"},
                    {"op": "set", "path": "settings.proxy_allow_lan", "value": false}
                  ]
                }
                """.trimIndent()

            val preview = (useCase.preview(packageJson) as SupportSettingsPreviewResult.Ready).preview

            assertEquals("redacted", preview.changes.first().previous)
            assertTrue(preview.hasSensitiveChanges)
            assertTrue(useCase.apply(packageJson) is SupportSettingsApplyResult.Success)
            assertEquals("system", repository.snapshot().appTheme)
            assertFalse(repository.snapshot().proxyAllowLan)
        }
}

private class FakeAppSettingsRepository(
    initial: AppSettings = AppSettings.getDefaultInstance(),
) : AppSettingsRepository {
    private val state = MutableStateFlow(initial)
    var beforeWrite: AppSettings.Builder.() -> Unit = {}

    override val settings: Flow<AppSettings> = state

    override suspend fun snapshot(): AppSettings = state.value

    override suspend fun update(transform: AppSettings.Builder.() -> Unit) {
        state.value =
            state.value
                .toBuilder()
                .apply(beforeWrite)
                .build()
        state.value =
            state.value
                .toBuilder()
                .apply(transform)
                .build()
    }

    override suspend fun replace(settings: AppSettings) {
        state.value =
            state.value
                .toBuilder()
                .apply(beforeWrite)
                .build()
        state.value = settings
    }
}
