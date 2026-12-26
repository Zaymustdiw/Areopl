package com.example.ytmusicbase.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ytmusicbase.MusicApp

private enum class LibraryFilter(val label: String) { All("All"), Playlists("Playlists"), History("History") }

@Composable
fun LibraryScreen(
    vm: MainViewModel,
    onSettings: () -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onOpenStats: () -> Unit,
) {
    val container = (LocalContext.current.applicationContext as MusicApp).container
    val library = container.library
    val actions = LocalActions.current
    val playlists by library.playlists.collectAsStateWithLifecycle()
    val history by library.history.collectAsStateWithLifecycle()
    val highlight by vm.highlight.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(LibraryFilter.All) }
    var creating by remember { mutableStateOf(false) }

    val showPlaylists = filter != LibraryFilter.History
    val showHistory = filter != LibraryFilter.Playlists

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "header") { ScreenHeader("Library", onSettings) }

        item(key = "chips") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(LibraryFilter.entries.toList()) { f ->
                    FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) })
                }
            }
        }

        item(key = "recap") { RecapBanner(onClick = onOpenStats) }

        item(key = "counts") {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CountCard("Songs", history.size, Modifier.weight(1f))
                CountCard("Playlists", playlists.size, Modifier.weight(1f))
            }
        }

        if (showPlaylists) {
            item(key = "playlists-title") {
                Row(
                    Modifier.fillMaxWidth().padding(end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SectionTitle("Playlists", Modifier.weight(1f))
                    FilledTonalButton(onClick = { creating = true }) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("New")
                    }
                }
            }
            if (playlists.isEmpty()) {
                item(key = "playlists-empty") {
                    Text(
                        "No playlists yet. Create one, or use \"Add to playlist\" on any song.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                }
            }
            items(playlists, key = { it.id }) { p ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenPlaylist(p.id) }
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(url = p.tracks.firstOrNull()?.artworkUrl, modifier = Modifier.size(56.dp), corner = 14.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${p.tracks.size} songs",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        if (showHistory) {
            item(key = "history-title") { SectionTitle("Recently played") }
            if (history.isEmpty()) {
                item(key = "history-empty") {
                    Text(
                        "Songs you play will show up here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                }
            }
            val shown = if (filter == LibraryFilter.History) history else history.take(10)
            items(shown, key = { "h:" + it.track.key }, contentType = { "track" }) { h ->
                val current = h.track.key == highlight.key
                TrackRow(
                    track = h.track,
                    current = current,
                    playing = current && highlight.playing,
                    onClick = { vm.playList(shown.map { it.track }, shown.indexOf(h)) },
                    onPlayNext = { vm.playNext(h.track) },
                    onAddToQueue = { vm.addToQueue(h.track) },
                )
            }
        }
    }

    if (creating) {
        TextInputDialog(
            title = "New playlist",
            confirm = "Create",
            onConfirm = { name ->
                library.createPlaylist(name)
                creating = false
                actions.message("Playlist created")
            },
            onDismiss = { creating = false },
        )
    }
}

@Composable
private fun RecapBanner(onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .padding(horizontal = 20.dp, vertical = 14.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(Brush.horizontalGradient(listOf(c.tertiaryContainer, c.primaryContainer)))
            .clickable(onClick = onClick)
            .padding(24.dp),
    ) {
        Column {
            Text(
                "Your listening stats",
                style = MaterialTheme.typography.titleLarge,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                color = c.onPrimaryContainer,
            )
            Text("Top songs, top artists and time spent", style = MaterialTheme.typography.bodyMedium, color = c.onPrimaryContainer.copy(alpha = 0.8f))
        }
        Icon(
            Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = c.onPrimaryContainer,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

@Composable
private fun CountCard(label: String, count: Int, modifier: Modifier) {
    Surface(modifier = modifier, shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(18.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            Text(
                "$count",
                style = MaterialTheme.typography.displaySmall,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
fun LocalPlaylistScreen(id: String, vm: MainViewModel, onBack: () -> Unit) {
    val container = (LocalContext.current.applicationContext as MusicApp).container
    val library = container.library
    val playlists by library.playlists.collectAsStateWithLifecycle()
    val highlight by vm.highlight.collectAsStateWithLifecycle()
    val playlist = playlists.firstOrNull { it.id == id }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    if (playlist == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    Column(Modifier.fillMaxSize()) {
        BackHeader(
            title = "Playlist",
            onBack = onBack,
            actions = {
                IconButton(onClick = { renaming = true }) { Icon(Icons.Rounded.Edit, contentDescription = "Rename") }
                IconButton(onClick = { deleting = true }) { Icon(Icons.Rounded.Delete, contentDescription = "Delete") }
            },
        )
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item(key = "header") {
                CollectionHeader(
                    title = playlist.name,
                    subtitle = "${playlist.tracks.size} songs",
                    imageUrl = playlist.tracks.firstOrNull()?.artworkUrl,
                    onPlay = { vm.playList(playlist.tracks) },
                    onShuffle = { vm.playList(playlist.tracks, shuffle = true) },
                )
            }
            if (playlist.tracks.isEmpty()) {
                item(key = "empty") {
                    EmptyState("Empty playlist", "Use \"Add to playlist\" on any song")
                }
            }
            itemsIndexed(playlist.tracks, key = { i, t -> "$i:${t.key}" }, contentType = { _, _ -> "track" }) { index, t ->
                val current = t.key == highlight.key
                TrackRow(
                    track = t,
                    current = current,
                    playing = current && highlight.playing,
                    onClick = { vm.playList(playlist.tracks, index) },
                    onPlayNext = { vm.playNext(t) },
                    onAddToQueue = { vm.addToQueue(t) },
                    onRemove = { library.removeFromPlaylist(id, index) },
                )
            }
        }
    }

    if (renaming) {
        TextInputDialog(
            title = "Rename playlist",
            confirm = "Save",
            initial = playlist.name,
            onConfirm = { library.renamePlaylist(id, it); renaming = false },
            onDismiss = { renaming = false },
        )
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete \"${playlist.name}\"?") },
            text = { Text("The songs themselves aren't deleted.") },
            confirmButton = {
                TextButton(onClick = { deleting = false; library.deletePlaylist(id) }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}
