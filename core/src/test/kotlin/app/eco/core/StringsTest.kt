package app.eco.core

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class StringsTest {
    @After fun back() = Strings.use("es", "es")

    private val one = Regex("""(?<![A-Za-z0-9_])t\("((?:[^"\\]|\\.)*)"""")
    private val two = Regex("""(?<![A-Za-z0-9_])tn\("((?:[^"\\]|\\.)*)", "((?:[^"\\]|\\.)*)"""")
    private val error = Regex("""Error::[A-Za-z]+ => "([^"]+)"""")
    private fun found(r: Regex, text: String) = r.findAll(text).flatMap { it.groupValues.drop(1) }

    /** Texts handed to t() and tn(), in the phone's code and in the computer's; errors from Rust are translated by the window. */
    private fun used(): Set<String> {
        val code = listOf(File("../app/src/main/kotlin"), File("src/main/kotlin")).flatMap { d -> d.walk().filter { it.extension == "kt" && it.name != "Strings.kt" }.toList() } + File("../desktop/ui/app.js")
        return code.flatMap { f -> f.readText().let { found(one, it) + found(two, it) } }.toSet() + found(error, File("../desktop/app/src/main.rs").readText())
    }

    @Test fun everyTextIsTranslatedToEveryLanguage() {
        val used = used()
        assertTrue("${used.size}", used.size > 150)
        for (language in Strings.languages.keys - "es") {
            val table = Strings.load(language)
            assertEquals("missing in $language", emptySet<String>(), used - table.keys)
            assertEquals("no longer used in $language", emptySet<String>(), table.keys - used)
            for ((text, translated) in table) {
                fun marks(s: String) = Regex("""\{[0-9]\}""").findAll(s).map { it.value }.toSortedSet().toList()
                assertEquals("$language: $text", marks(text), marks(translated)); assertTrue(translated.isNotBlank())
            }
        }
    }

    @Test fun followsTheSystemUnlessChosen() {
        Strings.use(null, "pt-BR"); assertEquals("pt", Strings.language)
        Strings.use(null, "ja"); assertEquals("en", Strings.language)
        Strings.use("de", "es"); assertEquals("de", Strings.language)
        Strings.use("xx", "es-ES"); assertEquals("es", Strings.language)
    }

    @Test fun fillsInValues() {
        assertEquals("a {1} b", t("a {1} {0}", "b")); assertEquals("1 x", tn("{0} x", "{0} xs", 1)); assertEquals("1.200 xs", tn("{0} x", "{0} xs", 1200, "1.200"))
    }
}
