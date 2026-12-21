package com.example.ytmusicbase.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ytmusicbase.MusicApp
import com.example.ytmusicbase.data.safeMessage
import com.example.ytmusicbase.modules.ModuleHealthResult
import com.example.ytmusicbase.modules.ModuleSettings
import com.example.ytmusicbase.modules.StepResult
import com.example.ytmusicbase.modules.SubsonicModule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class TestUi(val running: Boolean = false, val result: ModuleHealthResult? = null)

class ModulesViewModel(application: Application) : AndroidViewModel(application) {

    private val container = getApplication<MusicApp>().container
    private val settingsStore = container.settings

    val settings: StateFlow<ModuleSettings.State> = settingsStore.state

    private val _tests = MutableStateFlow<Map<String, TestUi>>(emptyMap())
    val tests: StateFlow<Map<String, TestUi>> = _tests.asStateFlow()

    fun setLocalEnabled(v: Boolean) = settingsStore.update { it.copy(localEnabled = v) }

    fun setSubsonicEnabled(v: Boolean) = settingsStore.update { it.copy(subsonicEnabled = v) }

    fun setSubsonicUrl(v: String) {
        settingsStore.update { it.copy(subsonicUrl = v) }
        clearTest(SubsonicModule.ID)
    }

    fun setSubsonicUser(v: String) {
        settingsStore.update { it.copy(subsonicUser = v) }
        clearTest(SubsonicModule.ID)
    }

    fun setSubsonicPassword(v: String) {
        settingsStore.update { it.copy(subsonicPassword = v) }
        clearTest(SubsonicModule.ID)
    }

    private fun clearTest(id: String) = _tests.update { it - id }

    fun test(id: String) {
        val module = container.registry.byId(id) ?: return
        if (_tests.value[id]?.running == true) return
        _tests.update { it + (id to TestUi(running = true)) }
        viewModelScope.launch {
            val result = try {
                withTimeoutOrNull(30_000) { module.testConnection() }
                    ?: failure("Timed out after 30 s")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure(e.safeMessage())
            }
            _tests.update { it + (id to TestUi(running = false, result = result)) }
        }
    }

    private fun failure(msg: String) =
        ModuleHealthResult(StepResult(false, msg), StepResult(false, "Skipped"))
}
