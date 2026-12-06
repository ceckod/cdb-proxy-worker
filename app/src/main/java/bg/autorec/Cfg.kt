package bg.autorec

import android.content.Context

/** Настройки, редактируеми от екрана на приложението (без нов билд). */
object Cfg {
    fun prefs(c: Context) = c.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    /** "a, b, c" -> ["a","b","c"] (малки букви) */
    fun words(c: Context, key: String): List<String> =
        (prefs(c).getString(key, "") ?: "").split(",", "\n").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
}
