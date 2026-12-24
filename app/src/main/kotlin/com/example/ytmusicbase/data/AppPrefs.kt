package com.example.ytmusicbase.data

import android.content.Context
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode(val label: String) { System("System"), Light("Light"), Dark("Dark") }

/** Seed colours the theme is generated from. [Dynamic] uses Material You wallpaper colours (Android 12+). */
enum class Palette(val label: String, val seed: Long) {
    Dynamic("Material You", 0xFF6750A4),
    Crimson("Crimson", 0xFFE53935),
    Ocean("Ocean", 0xFF1E88E5),
    Forest("Forest", 0xFF43A047),
    Violet("Violet", 0xFF8E24AA),
    Amber("Amber", 0xFFFFA000),
    Rose("Rose", 0xFFEC407A),
    Teal("Teal", 0xFF00897B),
}

/** App-wide user settings, persisted in SharedPreferences. */
class AppPrefs(context: Context) {

    @Immutable
    data class State(
        val themeMode: ThemeMode = ThemeMode.System,
        val palette: Palette = Palette.Crimson,
        val amoled: Boolean = false,
        val autoplay: Boolean = true,
        val recentSearches: List<String> = emptyList(),
    )

    private val prefs = context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(load(context))
    val state: StateFlow<State> = _state.asStateFlow()

    private fun load(context: Context): State {
        // Autoplay used to live in the "player" preferences file.
        val legacyAutoplay = context.getSharedPreferences("player", Context.MODE_PRIVATE)
            .getBoolean("autoplay", true)
        return State(
            themeMode = runCatching { ThemeMode.valueOf(prefs.getString("theme_mode", null).orEmpty()) }
                .getOrDefault(ThemeMode.System),
            palette = runCatching { Palette.valueOf(prefs.getString("palette", null).orEmpty()) }
                .getOrDefault(Palette.Crimson),
            amoled = prefs.getBoolean("amoled", false),
            autoplay = prefs.getBoolean("autoplay", legacyAutoplay),
            recentSearches = prefs.getString("recent", "").orEmpty()
                .split('\n').filter { it.isNotBlank() },
        )
    }

    @Synchronized
    fun update(block: (State) -> State) {
        val next = block(_state.value)
        prefs.edit()
            .putString("theme_mode", next.themeMode.name)
            .putString("palette", next.palette.name)
            .putBoolean("amoled", next.amoled)
            .putBoolean("autoplay", next.autoplay)
            .putString("recent", next.recentSearches.joinToString("\n"))
            .apply()
        _state.value = next
    }

    fun addRecentSearch(query: String) {
        val q = query.trim().replace('\n', ' ')
        if (q.isEmpty()) return
        update { s -> s.copy(recentSearches = (listOf(q) + s.recentSearches.filter { !it.equals(q, true) }).take(8)) }
    }

    fun clearRecentSearches() = update { it.copy(recentSearches = emptyList()) }
}
