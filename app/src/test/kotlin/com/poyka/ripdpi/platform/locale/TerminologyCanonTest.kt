package com.poyka.ripdpi.platform.locale

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TerminologyCanonTest {
    @Test
    fun `guided persona keeps its user vocabulary in every locale`() {
        val resourcesDir = File("src/main/res")
        val expectedGuidedLabels =
            mapOf(
                "values" to "Guided",
                "values-ru" to "С подсказками",
                "values-es" to "Guiado",
                "values-de" to "Geführt",
                "values-fr" to "Guidé",
                "values-fa" to "راهنمایی‌شده",
                "values-ar" to "موجّه",
                "values-zh-rCN" to "引导",
                "values-hi" to "निर्देशित",
                "values-pt-rBR" to "Guiado",
            )

        expectedGuidedLabels.forEach { (directory, expected) ->
            val values = featureStringValues(File(resourcesDir, directory))
            assertEquals("$directory persona label", expected, values.getValue("persona_guided"))
        }

        val englishValues = featureStringValues(File(resourcesDir, "values"))
        assertEquals("Interface mode", englishValues.getValue("settings_persona_title"))
    }

    @Test
    fun `home proxy-only label stays localized and matches the scope chip in every translated resource set`() {
        val resourcesDir = File("src/main/res")
        val englishStrings = featureStringValues(File(resourcesDir, "values"))
        val englishHomeLabel = englishStrings.getValue("status_mode_local_dpi_bypass")
        val translatedDirectories =
            listOf(
                "values-ru",
                "values-es",
                "values-de",
                "values-fr",
                "values-fa",
                "values-ar",
                "values-zh-rCN",
                "values-hi",
                "values-pt-rBR",
            )

        val offenders =
            translatedDirectories.mapNotNull { directory ->
                val values = featureStringValues(File(resourcesDir, directory))
                val homeLabel = values.getValue("status_mode_local_dpi_bypass")
                val configLabel = values.getValue("status_mode_proxy")
                if (homeLabel == configLabel && homeLabel != englishHomeLabel) {
                    null
                } else {
                    "$directory:home=$homeLabel:config=$configLabel"
                }
            }

        assertEquals("Proxy only labels leaked English or drifted: $offenders", emptyList<String>(), offenders)
    }

    @Test
    fun `app string resources do not expose retired M1 terminology`() {
        val resourcesDir = File("src/main/res")
        val configuredLocales =
            Regex("""android:name="([^"]+)"""")
                .findAll(File(resourcesDir, "xml/locales_config.xml").readText())
                .map { match -> match.groupValues[1] }
                .toSet()
        val expectedValueDirectories =
            configuredLocales.mapTo(linkedSetOf()) { locale ->
                when {
                    locale == "en" -> "values"
                    '-' in locale -> "values-${locale.substringBefore('-')}-r${locale.substringAfter('-')}"
                    else -> "values-$locale"
                }
            }
        val existingValueDirectories =
            resourcesDir
                .listFiles()
                .orEmpty()
                .filter { directory ->
                    directory.isDirectory && directory.name.startsWith("values")
                }.mapTo(linkedSetOf()) { directory -> directory.name }

        assertEquals(emptySet<String>(), expectedValueDirectories - existingValueDirectories)

        val stringFiles =
            expectedValueDirectories
                .asSequence()
                .flatMap { directory ->
                    File(resourcesDir, directory)
                        .walkTopDown()
                        .filter { file -> file.isFile && file.extension == "xml" }
                }.toList()

        val retiredTerms =
            listOf(
                "Desync method",
                "Strategy chain",
                "on-device packet strategies",
                "packet strategy controls",
                "Active packet transformation strategy",
                "CLI overrides chain",
                "VPN with Remote Server",
                "Local DPI Bypass",
                "LOCAL DPI BYPASS",
                "Configuration area",
            )

        val offenders =
            stringFiles.flatMap { file ->
                stringValueRegex
                    .findAll(file.readText())
                    .mapNotNull { match ->
                        val value = match.groups[2]?.value.orEmpty()
                        val term = retiredTerms.firstOrNull { term -> value.contains(term, ignoreCase = true) }
                        if (term == null) {
                            null
                        } else {
                            val name = match.groups[1]?.value.orEmpty()
                            "${file.relativeTo(resourcesDir)}:$name:$term"
                        }
                    }.toList()
            }

        assertTrue("Retired terminology still appears in string resources: $offenders", offenders.isEmpty())
    }

    private companion object {
        val stringValueRegex =
            Regex(
                """<string\s+name="([^"]+)"(?:\s+[^>]*)?>(.*?)</string>""",
                RegexOption.DOT_MATCHES_ALL,
            )

        fun featureStringValues(directory: File): Map<String, String> =
            directory
                .listFiles { file -> file.name.startsWith("strings") && file.extension == "xml" }
                .orEmpty()
                .sortedBy { it.name }
                .fold(emptyMap()) { acc, file -> acc + stringValues(file) }

        fun stringValues(file: File): Map<String, String> =
            stringValueRegex
                .findAll(file.readText())
                .associate { match ->
                    match.groups[1]!!.value to match.groups[2]!!.value
                }
    }
}
