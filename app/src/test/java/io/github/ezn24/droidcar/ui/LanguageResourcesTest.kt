package io.github.ezn24.droidcar.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class LanguageResourcesTest {
    private fun strings(folder: String): Map<String, String> {
        val file = File("src/main/res/$folder/strings.xml")
        val nodes =
            DocumentBuilderFactory
                .newInstance()
                .newDocumentBuilder()
                .parse(file)
                .getElementsByTagName("string")
        return (0 until nodes.length).associate { index ->
            val node = nodes.item(index)
            node.attributes.getNamedItem("name").nodeValue to node.textContent
        }
    }

    @Test
    fun unmatchedLocalesUseEnglishAndChineseTranslationsAreComplete() {
        val fallback = strings("values")
        assertEquals("System default", fallback["follow_system"])
        assertEquals("Car settings", fallback["car_settings"])
        for (locale in listOf("values-zh", "values-b+zh+Hant")) {
            assertEquals(locale, fallback.keys, strings(locale).keys)
        }
    }

    /** Placeholders must match, or a translation crashes where English does not. */
    @Test
    fun translationsUseTheSamePlaceholders() {
        fun placeholders(text: String) = Regex("""%\d+\$[sd]""").findAll(text).map { it.value }.toSortedSet()
        val fallback = strings("values")
        for (locale in listOf("values-zh", "values-b+zh+Hant")) {
            val translated = strings(locale)
            for ((name, text) in fallback) assertEquals("$locale $name", placeholders(text), placeholders(translated.getValue(name)))
        }
    }

    /**
     * Text for the user belongs in the string resources: about 40 messages were written into the code in simplified Chinese
     * and showed up in every language until 2026-12-28. The files listed read Chinese map screens or name the languages.
     */
    @Test
    fun noChineseTextInTheCode() {
        val allowed = setOf("NavText.kt", "NavAccessibilityService.kt", "CarPanels.kt", "SettingsPages.kt")
        val chinese = Regex(""""[^"\n]*[\u3400-\u9fff][^"\n]*"""")
        val found =
            File("src/main/java")
                .walkTopDown()
                .filter { it.extension == "kt" && it.name !in allowed }
                .flatMap { file ->
                    file
                        .readText()
                        .replace(Regex("""(?s)/\*.*?\*/"""), "")
                        .lineSequence()
                        .map { it.replace(Regex("""(^|\s)//.*$"""), "") }
                        .filter { chinese.containsMatchIn(it) }
                        .map { file.name + ": " + it.trim() }
                }.toList()
        assertEquals(emptyList<String>(), found)
    }
}
