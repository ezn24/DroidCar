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
}
