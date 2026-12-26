package com.example.ytmusicbase.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ytmusicbase.MusicApp

@Composable
fun ArtistScreen(id: String, name: String, vm: MainViewModel, browse: BrowseViewModel, onBack: () -> Unit) {
    val actions = LocalActions.current
    val artists by browse.artists.collectAsStateWithLifecycle()
    val highlight by vm.highlight.collectAsStateWithLifecycle()
    LaunchedEffect(id) { browse.loadArtist(id) }

    Column(Modifier.fillMaxSize()) {
        BackHeader(title = name, onBack = onBack)
        when (val load = artists[id] ?: Load.Loading) {
            is Load.Loading -> LoadingBox()
            is Load.Error -> Box(Modifier.padding(top = 16.dp)) {
                ErrorCard("Couldn't load artist - ${load.message}", onRetry = { browse.loadArtist(id, force = true) })
            }
            is Load.Ready -> {
                val a = load.data
                var expanded by rememberSaveable(id) { mutableStateOf(false) }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    item(key = "header") {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Artwork(url = a.imageUrl, modifier = Modifier.size(180.dp), corner = 90.dp)
                            Spacer(Modifier.height(16.dp))
                            Text(
                                a.name,
                                style = MaterialTheme.typography.headlineMedium,
                                fontFamily = FontFamily.Serif,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                            )
                            a.subscribers?.let {
                                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(Modifier.height(16.dp))
                            if (a.topSongs.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Button(onClick = { vm.playList(a.topSongs) }) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Play")
                                    }
                                    FilledTonalButton(onClick = { vm.play(a.topSongs.first()) }) {
                                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Radio")
                                    }
                                }
                            }
                            a.description?.let { d ->
                                Spacer(Modifier.height(16.dp))
                                Text(
                                    d,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = if (expanded) Int.MAX_VALUE else 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.clickable { expanded = !expanded },
                                )
                            }
                        }
                    }

                    a.sections.forEachIndexed { si, section ->
                        item(key = "t$si") { SectionTitle(section.title) }
                        if (section.songs.isNotEmpty()) {
                            itemsIndexed(section.songs, key = { i, t -> "s$si:$i:${t.key}" }, contentType = { _, _ -> "track" }) { i, t ->
                                val current = t.key == highlight.key
                                TrackRow(
                                    track = t,
                                    current = current,
                                    playing = current && highlight.playing,
                                    onClick = { vm.playList(section.songs, i) },
                                    onPlayNext = { vm.playNext(t) },
                                    onAddToQueue = { vm.addToQueue(t) },
                                )
                            }
                        }
                        if (section.links.isNotEmpty()) {
                            item(key = "l$si") {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 20.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    items(section.links) { l ->
                                        MediaCard(
                                            l.title, l.subtitle, l.imageUrl,
                                            round = l.kind == LinkKind.Artist,
                                            onClick = {
                                                if (l.kind == LinkKind.Artist) actions.openArtist(l.id, l.title)
                                                else actions.openCollection(l.kind, l.id, l.title)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CollectionScreen(kind: LinkKind, id: String, title: String, vm: MainViewModel, browse: BrowseViewModel, onBack: () -> Unit) {
    val container = (LocalContext.current.applicationContext as MusicApp).container
    val actions = LocalActions.current
    val collections by browse.collections.collectAsStateWithLifecycle()
    val highlight by vm.highlight.collectAsStateWithLifecycle()
    LaunchedEffect(kind, id) { browse.loadCollection(kind, id) }

    Column(Modifier.fillMaxSize()) {
        BackHeader(title = title, onBack = onBack)
        when (val load = collections[BrowseViewModel.collectionKey(kind, id)] ?: Load.Loading) {
            is Load.Loading -> LoadingBox()
            is Load.Error -> Box(Modifier.padding(top = 16.dp)) {
                ErrorCard("Couldn't load - ${load.message}", onRetry = { browse.loadCollection(kind, id, force = true) })
            }
            is Load.Ready -> {
                val c = load.data
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    item(key = "header") {
                        CollectionHeader(
                            title = c.title,
                            subtitle = c.subtitle,
                            imageUrl = c.imageUrl,
                            onPlay = { vm.playList(c.tracks) },
                            onShuffle = { vm.playList(c.tracks, shuffle = true) },
                            extra = {
                                IconButton(onClick = {
                                    val pid = container.library.createPlaylist(c.title)
                                    c.tracks.forEach { container.library.addToPlaylist(pid, it) }
                                    actions.message("Saved as playlist")
                                }) { Icon(Icons.Rounded.PlaylistAdd, contentDescription = "Save as playlist") }
                                c.artistId?.let { aid ->
                                    IconButton(onClick = { actions.openArtist(aid, c.subtitle?.substringBefore(" - ") ?: "Artist") }) {
                                        Icon(Icons.Rounded.Person, contentDescription = "Go to artist")
                                    }
                                }
                            },
                        )
                    }
                    if (c.tracks.isEmpty()) item(key = "empty") { EmptyState("No songs", "This list has no playable songs") }
                    itemsIndexed(c.tracks, key = { i, t -> "$i:${t.key}" }, contentType = { _, _ -> "track" }) { i, t ->
                        val current = t.key == highlight.key
                        TrackRow(
                            track = t,
                            current = current,
                            playing = current && highlight.playing,
                            onClick = { vm.playList(c.tracks, i) },
                            onPlayNext = { vm.playNext(t) },
                            onAddToQueue = { vm.addToQueue(t) },
                        )
                    }
                }
            }
        }
    }
}
