package app.eco

import android.content.Context
import android.content.res.Resources
import app.eco.core.Strings
import app.eco.core.t

/** Language of the texts: the phone's, unless another one is chosen. */
class LanguageChoice(context: Context, private val changed: () -> Unit) {
    private val saved = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    val chosen: String? get() = saved.getString("language", null)

    fun apply() = Strings.use(chosen, Resources.getSystem().configuration.locales[0].language)

    fun choose(code: String?) {
        saved.edit().putString("language", code).apply()
        apply()
        changed()
    }

    fun shown(): String = Strings.languages.getValue(Strings.language).let { if (chosen == null) "$it · " + t("automático") else it }
}
