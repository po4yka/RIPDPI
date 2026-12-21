package com.poyka.ripdpi.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SerializationJsonSourceRulesTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val jsonBuilder = Regex("""(?:kotlinx\.serialization\.json\.)?Json\s*\{""")
    private val testSourceSet = Regex("""/src/(?:test|androidTest)[^/]*/""")
    private val sharedJsonFile =
        normalizedPath(
            "external/android-libraries/core/engine-model/src/main/kotlin/com/poyka/ripdpi/serialization/RipDpiJson.kt",
        )

    @Test
    fun `production Json builders stay centralized`() {
        val offenders =
            productionKotlinSources()
                .filter { file ->
                    file.normalizedPath() != sharedJsonFile && jsonBuilder.containsMatchIn(file.readText())
                }.map { it.relativeTo(repoRoot()).path }
                .sorted()
                .toList()

        assertTrue("Production Json builders must use shared serialization instances: $offenders", offenders.isEmpty())
    }

    @Test
    fun `production source scan includes the Android dependency and excludes unrelated checkouts`() {
        for (rootIsWorktree in listOf(false, true)) {
            val root = temporaryFolder.newFolder()
            val gitMarker = File(root, ".git")
            if (rootIsWorktree) gitMarker.writeText("gitdir: elsewhere") else gitMarker.mkdir()

            fun source(path: String): File =
                File(root, path).apply {
                    requireNotNull(parentFile).mkdirs()
                    writeText("val local = Json { }")
                }

            val current = source("core/src/main/kotlin/CurrentViolation.kt")
            source("nested/app/src/main/kotlin/OtherViolation.kt")
            source("app/src/play/kotlin/PlayViolation.kt")
            source("app/src/testPlay/kotlin/PlayUnitTest.kt")
            source("app/src/androidTestExtended/kotlin/ExtendedDeviceTest.kt")
            source("core/src/testFixtures/kotlin/SharedFixtures.kt")
            source(".worktrees/foreign/core/src/main/kotlin/ForeignViolation.kt")
            File(root, ".worktrees/foreign/.git").writeText("gitdir: elsewhere")
            source("external/android-libraries/core/engine/src/main/kotlin/LibraryViolation.kt")
            File(root, "external/android-libraries/.git").writeText("gitdir: elsewhere")
            source("other-copy/app/src/main/kotlin/ForeignViolation.kt")
            File(root, "other-copy/.git").mkdir()

            assertEquals(
                setOf(
                    "app/src/play/kotlin/PlayViolation.kt",
                    "core/src/main/kotlin/CurrentViolation.kt",
                    "nested/app/src/main/kotlin/OtherViolation.kt",
                    "external/android-libraries/core/engine/src/main/kotlin/LibraryViolation.kt",
                ),
                productionKotlinSources(root).map { it.relativeTo(root).invariantSeparatorsPath }.toSet(),
            )
            assertTrue(jsonBuilder.containsMatchIn(current.readText()))
        }
    }

    private fun productionKotlinSources(root: File = repoRoot()): Sequence<File> =
        root
            .walkTopDown()
            .onEnter { dir ->
                (dir == root || dir == File(root, "external/android-libraries") || !File(dir, ".git").exists()) &&
                    dir.name !in setOf(".claude", ".git", ".gradle", "build") &&
                    !dir.path.contains("/build/")
            }.filter { file ->
                file.isFile &&
                    file.extension == "kt" &&
                    (file.path.contains("/app/") || file.path.contains("/core/")) &&
                    !testSourceSet.containsMatchIn(file.invariantSeparatorsPath)
            }

    private fun repoRoot(): File {
        var current = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (!File(current, "settings.gradle.kts").isFile) {
            current = requireNotNull(current.parentFile)
        }
        return current
    }

    private fun File.normalizedPath(): String = normalizedPath(relativeTo(repoRoot()).path)

    private fun normalizedPath(path: String): String = path.replace(File.separatorChar, '/')
}
