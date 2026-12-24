package app.eco.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Texts of the app. They are written in Spanish in the code, and i18n/strings/<language>.json gives the other languages;
 * the Windows app uses the same files. A text without a translation stays in Spanish.
 */
object Strings {
    /** In their own language, as they are offered. */
    val languages = linkedMapOf("es" to "Español", "en" to "English", "pt" to "Português", "fr" to "Français", "it" to "Italiano", "de" to "Deutsch")

    @Volatile var language = "es"; private set
    @Volatile private var table = emptyMap<String, String>()

    /** [chosen] by hand, or null to follow the [system]. A system language that Eco does not speak gives English. */
    fun use(chosen: String?, system: String) {
        val next = chosen?.takeIf { it in languages } ?: system.lowercase().take(2).takeIf { it in languages } ?: "en"
        table = load(next)
        language = next
    }

    fun load(language: String): Map<String, String> {
        if (language == "es") return emptyMap()
        val text = Strings::class.java.getResource("/strings/$language.json")?.readText() ?: return emptyMap()
        return Json.parseToJsonElement(text).jsonObject.mapValues { it.value.jsonPrimitive.content }
    }

    internal fun find(text: String) = table[text] ?: text
}

/** [text] in the current language, with {0}, {1}… replaced by [values]. */
fun t(text: String, vararg values: Any): String =
    placeholder.replace(Strings.find(text)) { m -> values.getOrNull(m.groupValues[1].toInt())?.toString() ?: m.value }

/** Picks between one and several; {0} is the number. */
fun tn(one: String, many: String, n: Long, shown: Any = n): String = t(if (n == 1L) one else many, shown)

private val placeholder = Regex("""\{([0-9])\}""")
