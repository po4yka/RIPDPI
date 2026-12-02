package com.poyka.ripdpi.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DesignSystemSourceRulesTest {
    private val repoRoot =
        generateSequence(File(".").canonicalFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
    private val mainAppRoot = File(repoRoot, "app/src/main/kotlin/com/poyka/ripdpi")
    private val mainUiRoot = File(repoRoot, "app/src/main/kotlin/com/poyka/ripdpi/ui")
    private val screenUiRoot = File(mainUiRoot, "screens")

    @Test
    fun `ui sources only import icons through RipDpiIcons`() {
        assertNoOffendingFiles(
            files = uiSourceFiles(),
            allowedPaths = setOf("app/src/main/kotlin/com/poyka/ripdpi/ui/theme/RipDpiIcons.kt"),
            message = "Raw Material icon usage is not allowed outside RipDpiIcons.kt",
        ) { source ->
            rawMaterialIconUsage.containsMatchIn(source.text)
        }
    }

    @Test
    fun `ui sources route interaction semantics through shared primitives`() {
        assertNoOffendingFiles(
            files = uiSourceFiles(),
            allowedPaths = setOf("app/src/main/kotlin/com/poyka/ripdpi/ui/components/foundation/RipDpiInteraction.kt"),
            message = "Direct clickable usage bypasses shared RIPDPI interaction semantics",
        ) { source ->
            rawClickableUsage.containsMatchIn(source.text)
        }
    }

    @Test
    fun `screens use shared design-system wrappers for governed Material primitives`() {
        assertNoOffendingFiles(
            files = uiSourceFiles(screenUiRoot),
            message =
                "Screens must use shared RIPDPI wrappers for actions, inputs, modals, menus, " +
                    "and navigation chrome",
        ) { source ->
            governedMaterialCalls.containsMatchIn(source.text)
        }
    }

    @Test
    fun `screens use shared design-system wrappers for loading indicators`() {
        assertNoOffendingFiles(
            files = uiSourceFiles(screenUiRoot),
            // The stealth-score meter encodes its verdict in the fill color, so it is a meter rather
            // than a loading state; RipDpiProgressBar is fixed to the foreground/muted palette.
            allowedPaths =
                setOf("app/src/main/kotlin/com/poyka/ripdpi/ui/screens/detection/DetectionResultCards.kt"),
            message = "Screens must use RipDpiSpinner or RipDpiProgressBar for loading states",
        ) { source ->
            governedProgressCalls.containsMatchIn(source.text)
        }
    }

    @Test
    fun `diagnostics tool headers report liveness alongside tone`() {
        // Every tool state folds Running into DiagnosticsTone.Info, which the StatusIndicator palette
        // renders as Idle, so a header that reads tone alone shows a running probe as inert while a
        // finished one pulses. The header is copy-pasted per tool, so pair the two calls by count
        // rather than parsing a multi-line argument list.
        val toneReads = Regex("\\btool\\.state\\.tone\\(\\)")
        val livenessReads = Regex("\\btool\\.state\\.running\\(\\)")

        assertNoOffendingFiles(
            files = uiSourceFiles(screenUiRoot),
            message = "A tool header reading tool.state.tone() must also pass pulsing = tool.state.running()",
        ) { source ->
            toneReads.findAll(source.text).count() != livenessReads.findAll(source.text).count()
        }
    }

    @Test
    fun `animation sources consume shared motion tokens`() {
        val animationImport = Regex("^import androidx\\.compose\\.animation", RegexOption.MULTILINE)

        assertNoOffendingFiles(
            files = uiSourceFiles(),
            allowedPaths = setOf("app/src/main/kotlin/com/poyka/ripdpi/ui/theme/RipDpiMotion.kt"),
            message = "Compose animation usage must consume RipDpiThemeTokens.motion",
        ) { source ->
            animationImport.containsMatchIn(source.text) &&
                !source.text.contains("RipDpiThemeTokens.motion")
        }
    }

    @Test
    fun `ui sources do not opt in to Material 3 Expressive APIs`() {
        assertNoOffendingFiles(
            files = uiSourceFiles(),
            message = "Experimental Material 3 Expressive opt-ins are not allowed in the UI layer",
        ) { source ->
            source.text.contains("ExperimentalMaterial3ExpressiveApi")
        }
    }

    @Test
    fun `only the app theme selects platform dynamic color palettes`() {
        val dynamicPaletteUsage =
            Regex("\\b(dynamicLightColorScheme|dynamicDarkColorScheme|DynamicColors)\\b")

        assertNoOffendingFiles(
            files = uiSourceFiles(mainAppRoot),
            message = "platform dynamic color palettes are selected only in RipDpiTheme",
        ) { source ->
            source.path != "app/src/main/kotlin/com/poyka/ripdpi/ui/theme/RipDpiTheme.kt" &&
                dynamicPaletteUsage.containsMatchIn(source.text)
        }
    }

    @Test
    fun `accent container token is not used as foreground content`() {
        val foregroundOnlyFiles =
            setOf(
                "app/src/main/kotlin/com/poyka/ripdpi/ui/screens/diagnostics/tools/blockcheck/BlockcheckRoute.kt",
                "app/src/main/kotlin/com/poyka/ripdpi/ui/screens/detection/check/DetectionHistoryCommunityCards.kt",
                "app/src/main/kotlin/com/poyka/ripdpi/ui/screens/detection/DetectionResultCards.kt",
                "app/src/main/kotlin/com/poyka/ripdpi/ui/screens/diagnostics/history/cards/HistoryFilters.kt",
                "app/src/main/kotlin/com/poyka/ripdpi/ui/screens/settings/advanced/handlers/DesyncSection.kt",
            )
        val directAccentContent =
            Regex("""\b(?:contentColor|tint)\s*=\s*colors\.accent\b""")
        val governedPaths =
            foregroundOnlyFiles +
                "app/src/main/kotlin/com/poyka/ripdpi/ui/screens/diagnostics/tools/pcap/PcapViewerScreen.kt"

        // Two tiers. The per-file denylist stays as-is: in those files any accent use at all is wrong.
        // The narrower content-role regex now sweeps the whole UI tree, so a new screen that tints
        // content with the container token is caught instead of being invisible to a hardcoded list.
        assertNoOffendingFiles(
            files = governedPaths.map(::uiSource),
            message = "The accent token is a container role; use accentForeground, foreground, or info for content",
        ) { source ->
            source.path in foregroundOnlyFiles && source.text.contains("colors.accent")
        }

        assertNoOffendingFiles(
            files = uiSourceFiles(),
            message = "The accent token is a container role; use accentForeground, foreground, or info for content",
        ) { source ->
            directAccentContent.containsMatchIn(source.text)
        }
    }

    // Call sites rather than import lines: an import check is bypassed by a fully-qualified call,
    // an aliased import or a same-file typealias, and the construct itself cannot hide the same way.
    //
    // The leading \\b on every alternative is load-bearing. Without it `Button\\s*\\(` also matches the
    // tail of `RipDpiButton(`, `RipDpiTextButton(` and friends, which would fail dozens of files that are
    // using the wrappers exactly as intended.
    private val rawMaterialIconUsage = Regex("\\bIcons\\.")

    private val rawClickableUsage = Regex("\\.clickable\\s*[({]")

    private val governedProgressCalls =
        Regex("\\b(CircularProgressIndicator|LinearProgressIndicator)\\s*\\(")

    private val governedMaterialCalls =
        Regex(
            "\\b(AlertDialog|AssistChip|Button|DropdownMenu|ElevatedButton|FilterChip|" +
                "IconButton|InputChip|ModalBottomSheet|NavigationBar|NavigationBarItem|" +
                "OutlinedButton|OutlinedTextField|Snackbar|SuggestionChip|Switch|" +
                "TextButton|TextField)\\s*\\(",
        )

    private fun uiSource(path: String): UiSource {
        val file =
            sequenceOf(
                File(repoRoot, path),
                File(repoRoot, path.removePrefix("app/")),
            ).firstOrNull(File::isFile)

        checkNotNull(file) { "Unable to resolve UI source: $path" }
        return UiSource(path = path, text = file.readText())
    }

    private fun uiSourceFiles(root: File = mainUiRoot): List<UiSource> =
        root
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .map { file ->
                UiSource(
                    path = file.relativeTo(repoRoot).path.replace(File.separatorChar, '/'),
                    text = file.readText(),
                )
            }.toList()

    private fun assertNoOffendingFiles(
        files: List<UiSource>,
        message: String,
        allowedPaths: Set<String> = emptySet(),
        isOffending: (UiSource) -> Boolean,
    ) {
        val offendingFiles =
            files
                .filterNot { it.path in allowedPaths }
                .filter(isOffending)
                .map { it.path }

        assertTrue(
            "$message: $offendingFiles",
            offendingFiles.isEmpty(),
        )
    }

    private data class UiSource(
        val path: String,
        val text: String,
    )
}
