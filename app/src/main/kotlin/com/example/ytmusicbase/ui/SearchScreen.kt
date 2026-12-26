package com.example.ytmusicbase.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ytmusicbase.MusicApp

private val FALLBACK_MOODS = listOf("Chill", "Workout", "Focus", "Party", "Romance", "Sleep", "Commute", "Feel-good")

@Composable
fun SearchScreen(vm: MainViewModel, browse: BrowseViewModel, onSettings: () -> Unit) {
    val container = (LocalContext.current.applicationContext as MusicApp).container
    val search by vm.searchState.collectAsStateWithLifecycle()
    val highlight by vm.highlight.collectAsStateWithLifecycle()
    val query = vm.query
    val prefs by container.appPrefs.state.collectAsStateWithLifecycle()
    val moods by browse.moods.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current

    LaunchedEffect(Unit) { browse.loadMoods() }

    val showResults = query.isNotBlank() && !search.editing
    val showSuggestions = query.isNotBlank() && search.editing

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader("Search", onSettings)
        SearchField(
            query = query,
            onQueryChange = vm::onQueryChange,
            onClear = vm::clearQuery,
            onFocus = { vm.setEditing(true) },
            onSearch = {
                focus.clearFocus()
                vm.search()
            },
        )
        if (search.searching) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp))
        } else {
            Spacer(Modifier.height(12.dp))
        }

        when {
            showSuggestions -> LazyColumn(Modifier.fillMaxSize()) {
                items(search.suggestions, key = { it }) { s ->
                    SuggestionRow(s, onPick = { focus.clearFocus(); vm.searchFor(s) }, onFill = { vm.onQueryChange(s) })
                }
            }

            showResults && search.searchError != null -> ErrorCard(search.searchError!!, onRetry = vm::search)

            showResults && search.results.isNotEmpty() -> LazyColumn(Modifier.fillMaxSize()) {
                if (search.warnings.isNotEmpty()) {
                    item(key = "warnings") {
                        Text(
                            search.warnings.joinToString("\n"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                        )
                    }
                }
                items(search.results, key = { it.key }, contentType = { "track" }) { t ->
                    val current = t.key == highlight.key
                    TrackRow(
                        track = t,
                        current = current,
                        playing = current && highlight.playing,
                        onClick = { vm.play(t) },
                        onPlayNext = { vm.playNext(t) },
                        onAddToQueue = { vm.addToQueue(t) },
                    )
                }
            }

            showResults && search.searching -> Unit

            showResults -> EmptyState("No songs found", "Try a different search")

            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (prefs.recentSearches.isNotEmpty()) {
                    item(key = "recent") {
                        Column {
                            Row(
                                Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Recent", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                TextButton(onClick = { container.appPrefs.clearRecentSearches() }) { Text("Clear") }
                            }
                            prefs.recentSearches.forEach { q ->
                                SuggestionRow(
                                    q,
                                    onPick = { focus.clearFocus(); vm.searchFor(q) },
                                    onFill = { vm.onQueryChange(q) },
                                    icon = Icons.Rounded.History,
                                )
                            }
                        }
                    }
                }
                item(key = "moods-title") { SectionTitle("Moods and moments") }
                val tiles = if (moods.isEmpty()) FALLBACK_MOODS.map { Mood(it, null) } else moods
                items(tiles.chunked(2), key = { row -> row.first().title }) { row ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        row.forEach { m ->
                            MoodTile(m, Modifier.weight(1f)) {
                                focus.clearFocus()
                                vm.searchFor("${m.title} music")
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
    onFocus: () -> Unit,
    onSearch: () -> Unit,
) {
    val container = MaterialTheme.colorScheme.surfaceContainerHigh
    TextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .onFocusChanged { if (it.isFocused) onFocus() },
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        placeholder = { Text("Songs, artists, albums") },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = onClear) { Icon(Icons.Rounded.Close, contentDescription = "Clear") }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = container,
            unfocusedContainerColor = container,
            disabledContainerColor = container,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
        ),
    )
}

@Composable
private fun SuggestionRow(
    text: String,
    onPick: () -> Unit,
    onFill: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector = Icons.Rounded.Search,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPick)
            .padding(start = 20.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1)
        IconButton(onClick = onFill) {
            Icon(Icons.Rounded.NorthWest, contentDescription = "Use suggestion", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun MoodTile(mood: Mood, modifier: Modifier, onClick: () -> Unit) {
    val base = mood.color?.let { Color(((0xFF000000L or (it and 0xFFFFFFL)).toInt())) }
        ?: MaterialTheme.colorScheme.primaryContainer
    val tint = lerp(base, Color.Black, 0.35f)
    Box(
        modifier = modifier
            .height(72.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(tint)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            mood.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 2,
        )
    }
}
