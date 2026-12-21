package com.example.ytmusicbase.modules

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persists module switches and the Subsonic connection. Everything lives in private
 * SharedPreferences, which means the Subsonic password is stored unencrypted in app-private storage.
 */
class ModuleSettings(context: Context) {

    data class State(
        val localEnabled: Boolean = false,
        val subsonicEnabled: Boolean = false,
        val subsonicUrl: String = "",
        val subsonicUser: String = "",
        val subsonicPassword: String = "",
    )

    private val prefs = context.getSharedPreferences("modules", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(
        State(
            localEnabled = prefs.getBoolean("local_enabled", false),
            subsonicEnabled = prefs.getBoolean("subsonic_enabled", false),
            subsonicUrl = prefs.getString("subsonic_url", "").orEmpty(),
            subsonicUser = prefs.getString("subsonic_user", "").orEmpty(),
            subsonicPassword = prefs.getString("subsonic_password", "").orEmpty(),
        ),
    )
    val state: StateFlow<State> = _state.asStateFlow()

    @Synchronized
    fun update(block: (State) -> State) {
        val next = block(_state.value)
        prefs.edit()
            .putBoolean("local_enabled", next.localEnabled)
            .putBoolean("subsonic_enabled", next.subsonicEnabled)
            .putString("subsonic_url", next.subsonicUrl)
            .putString("subsonic_user", next.subsonicUser)
            .putString("subsonic_password", next.subsonicPassword)
            .apply()
        _state.value = next
    }
}
