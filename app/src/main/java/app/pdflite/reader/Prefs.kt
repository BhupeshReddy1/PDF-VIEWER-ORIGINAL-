package app.pdflite.reader

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Tiny settings store (theme + "invert pages"). */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _theme = MutableStateFlow(
        runCatching { ThemeMode.valueOf(sp.getString("theme", null) ?: "SYSTEM") }
            .getOrDefault(ThemeMode.SYSTEM)
    )
    val theme: StateFlow<ThemeMode> = _theme.asStateFlow()

    private val _invert = MutableStateFlow(sp.getBoolean("invert", false))
    val invert: StateFlow<Boolean> = _invert.asStateFlow()

    fun cycleTheme() {
        val all = ThemeMode.values()
        val next = all[(_theme.value.ordinal + 1) % all.size]
        sp.edit().putString("theme", next.name).apply()
        _theme.value = next
    }

    fun toggleInvert() {
        val next = !_invert.value
        sp.edit().putBoolean("invert", next).apply()
        _invert.value = next
    }
}
