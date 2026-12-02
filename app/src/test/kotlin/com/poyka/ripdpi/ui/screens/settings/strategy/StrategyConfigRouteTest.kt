package com.poyka.ripdpi.ui.screens.settings.strategy

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.poyka.ripdpi.R
import com.poyka.ripdpi.service.catalog.lua.LuaAssetManager
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import com.poyka.ripdpi.ui.theme.state.WarningBannerTone
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StrategyConfigRouteTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun luaStrategyConfigYamlPersistsTunnelReadableLuaStep() {
        val yaml =
            luaStrategyConfigYaml(
                function = "candidate",
                scriptPath = "candidate.lua",
            )

        assertEquals(
            """
            version: 1
            strategies:
              - id: "lua:candidate"
                steps:
                  - type: lua
                    function: "candidate"
                    script_paths:
                      - "candidate.lua"
            """.trimIndent(),
            yaml,
        )
    }

    @Test
    fun `bundled strategy YAML loads its helper library first`() {
        val yaml = luaStrategyConfigYaml("http_domcase", "zapret-antidpi.lua")

        assertEquals(
            """
            version: 1
            strategies:
              - id: "lua:http_domcase"
                steps:
                  - type: lua
                    function: "http_domcase"
                    script_paths:
                      - "zapret-lib.lua"
                      - "zapret-antidpi.lua"
            """.trimIndent(),
            yaml,
        )
    }

    @Test
    fun `Lua draft preview accepts absolute bundled paths and rejects paths outside the jail`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val jail = LuaAssetManager.targetDirectory(context)
        val bundled = jail.resolve("zapret-antidpi.lua")
        val yaml = luaDraftCompatibilityYaml(jail.path, " ${bundled.path} ", " http_domcase ")

        assertEquals(luaStrategyConfigYaml("http_domcase", "zapret-antidpi.lua"), yaml)
        assertNull(luaDraftCompatibilityYaml(jail.path, jail.parentFile!!.resolve("outside.lua").path, "http_domcase"))
    }

    @Test
    fun `save cleanup failure banner never exposes a raw internal path`() =
        runTest {
            val rawPath = "/data/user/0/com.poyka.ripdpi/no_backup/private.json"
            val context: Context = ApplicationProvider.getApplicationContext()
            val store =
                object : StrategyConfigDraftStore {
                    override suspend fun restore(sessionId: String): StrategyConfigDraftRestoreResult =
                        StrategyConfigDraftRestoreResult.MissingOrCorrupt

                    override suspend fun persist(
                        sessionId: String,
                        session: StrategyConfigEditorSession,
                    ) = Unit

                    override suspend fun delete(sessionId: String): Unit = throw IllegalStateException(rawPath)
                }
            val viewModel = StrategyConfigEditorViewModel(SavedStateHandle(), store)
            viewModel.syncBuiltIn("tcp: split")
            viewModel.update { copy(configText = "tcp: saved") }
            val request = requireNotNull(viewModel.beginSave())

            val banner =
                runStrategyConfigRouteSave(context, viewModel, request) {
                    StrategyConfigBanner(
                        title = "saved",
                        message = "saved",
                        tone = WarningBannerTone.Info,
                        saved = true,
                    )
                }

            assertEquals(context.getString(R.string.update_error_unknown), banner.message)
            assertFalse(banner.message.contains(rawPath))
            assertFalse(requireNotNull(viewModel.session).isSaving)
            assertFalse(banner.saved)
        }

    @Test
    fun `draft persistence error takes precedence over an older banner`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val previous =
            StrategyConfigBanner(
                title = "Saved",
                message = "Saved for the next connection",
                tone = WarningBannerTone.Info,
            )

        val failure = resolveStrategyConfigRouteBanner(context, previous, hasPersistenceError = true)

        assertEquals(context.getString(R.string.strategy_config_draft_save_failed_title), failure?.title)
        assertEquals(context.getString(R.string.strategy_config_draft_save_failed_body), failure?.message)
        assertEquals(WarningBannerTone.Error, failure?.tone)
        assertEquals(previous, resolveStrategyConfigRouteBanner(context, previous, hasPersistenceError = false))
    }
}
