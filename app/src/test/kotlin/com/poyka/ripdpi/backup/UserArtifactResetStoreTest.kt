package com.poyka.ripdpi.backup

import android.content.Context
import android.content.ContextWrapper
import com.poyka.ripdpi.pcap.PcapCaptureRuntimeController
import com.poyka.ripdpi.pcap.PcapController
import com.poyka.ripdpi.platform.SystemAppClock
import com.poyka.ripdpi.ui.screens.settings.strategy.FileStrategyConfigDraftStore
import com.poyka.ripdpi.ui.screens.settings.strategy.StrategyConfigEditorSession
import com.poyka.ripdpi.ui.screens.settings.strategy.newStrategyConfigSessionId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class UserArtifactResetStoreTest {
    @Test
    fun `reset deletes user files and preference stores`() =
        runTest {
            val baseContext = RuntimeEnvironment.getApplication()
            val isolatedFilesDir = Files.createTempDirectory("user-artifact-reset").toFile()
            val preferencePrefix = "${isolatedFilesDir.name}-"
            val context =
                object : ContextWrapper(baseContext) {
                    override fun getFilesDir() = isolatedFilesDir

                    override fun getNoBackupFilesDir() = isolatedFilesDir.resolve("no_backup")

                    override fun getSharedPreferences(
                        name: String,
                        mode: Int,
                    ) = baseContext.getSharedPreferences("$preferencePrefix$name", mode)
                }
            val preferences =
                listOf(
                    "pin_lockout",
                    "app_lock",
                    "detection_check_prefs",
                    "backup_share_prefs",
                    "preset_state",
                    "detection_history",
                    "community_comparison",
                    "config_editor_recovery_secure",
                    "selector_shortcut_capability",
                    "server_capability_cache",
                    "subscription_user_checks",
                )
            val artifactFiles =
                listOf(
                    "probe_result_cache.json",
                    "crash-reports/crash_latest.json",
                    "logs/app_log.txt",
                    "native_panics/panic.txt",
                    "pcap/capture.pcap",
                    "diagnostics-prepared/lease/report.zip",
                )
            try {
                val keylog =
                    context.filesDir.resolve("keylogs/tls.keys").apply {
                        parentFile?.mkdirs()
                        writeText("secret")
                    }
                artifactFiles.forEach { path ->
                    context.filesDir.resolve(path).apply {
                        parentFile?.mkdirs()
                        writeText("user-data")
                    }
                }
                preferences.forEach { name ->
                    context
                        .getSharedPreferences(name, Context.MODE_PRIVATE)
                        .edit()
                        .putString("seed", "value")
                        .commit()
                }

                val drafts = context.noBackupFilesDir.resolve(StrategyConfigDraftDirectoryName)
                FileStrategyConfigDraftStore(context, SystemAppClock)
                    .persist(newStrategyConfigSessionId(), StrategyConfigEditorSession.initial("tcp: split"))
                assertTrue(drafts.listFiles().orEmpty().isNotEmpty())
                val other = context.noBackupFilesDir.resolve("keep.txt").apply { writeText("unrelated") }
                val unrelated = context.filesDir.resolve("keep.txt").apply { writeText("unrelated") }
                val rotated = context.filesDir.resolve("keylogs/tls.keys.123").apply { writeText("rotated") }
                Files.createSymbolicLink(context.filesDir.resolve("keylogs/link").toPath(), unrelated.toPath())

                DefaultUserArtifactResetStore(context, PcapCaptureRuntimeController(PcapController(context))).clearAll()

                assertTrue(unrelated.isFile)
                assertTrue(other.isFile)
                assertFalse(drafts.exists())
                assertFalse(rotated.exists())
                assertFalse(keylog.exists())
                artifactFiles.forEach { path ->
                    assertFalse(context.filesDir.resolve(path).exists())
                }
                preferences.forEach { name ->
                    assertFalse(context.getSharedPreferences(name, Context.MODE_PRIVATE).contains("seed"))
                }
            } finally {
                preferences.forEach { name ->
                    context
                        .getSharedPreferences(name, Context.MODE_PRIVATE)
                        .edit()
                        .clear()
                        .commit()
                }
                isolatedFilesDir.deleteRecursively()
            }
        }
}
