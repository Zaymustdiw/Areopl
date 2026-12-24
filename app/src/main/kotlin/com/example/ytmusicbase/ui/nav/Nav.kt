package com.example.ytmusicbase.ui.nav

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import com.example.ytmusicbase.ui.LinkKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

@Immutable
sealed interface Route {
    // Bottom-navigation tabs
    data object Home : Route
    data object Search : Route
    data object Library : Route
    data object Stats : Route

    // Pushed screens
    data class Artist(val id: String, val name: String) : Route
    data class Collection(val kind: LinkKind, val id: String, val title: String) : Route
    data class LocalPlaylist(val id: String) : Route
    data object Settings : Route
    data object Modules : Route
}

val Route.isTab: Boolean get() = this is Route.Home || this is Route.Search || this is Route.Library || this is Route.Stats

/** A tiny back stack. Lives in a ViewModel so it survives rotation. */
class NavViewModel : ViewModel() {
    private val _stack = MutableStateFlow<List<Route>>(listOf(Route.Home))
    val stack: StateFlow<List<Route>> = _stack.asStateFlow()

    fun push(route: Route) = _stack.update { if (it.last() == route) it else it + route }

    /** Returns false when already at the root. */
    fun pop(): Boolean {
        if (_stack.value.size <= 1) return false
        _stack.update { it.dropLast(1) }
        return true
    }

    /** Switching tabs clears everything pushed on top. */
    fun switchTab(tab: Route) = _stack.update { listOf(tab) }
}
