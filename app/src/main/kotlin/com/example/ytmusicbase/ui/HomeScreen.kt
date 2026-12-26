package com.example.ytmusicbase.ui

import androidx.compose.foundation.background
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ytmusicbase.MusicApp
import androidx.compose.ui.platform.LocalContext
import com.example.ytmusicbase.modules.Track

@Composable
fun HomeScreen(
    vm: MainViewModel,
    browse: BrowseViewModel,
    onSettings: () -> Unit,
) {
    val container = (LocalContext.current.applicationContext as MusicApp).container
    val actions = LocalActions.current
    val home by browse.home.collectAsStateWithLifecycle()
    val similar by browse.similar.collectAsStateWithLifecycle()
    val history by container.library.history.collectAsStateWithLifecycle()
    val playlists by container.library.playlists.collectAsStateWithLifecycle()
    val refreshing by browse.refreshing.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { browse.loadHome() }

    val recent = remember(history) { history.take(15).map { it.track } }

    fun roll() {
        val pool = (history.map { it.track } + playlists.flatMap { it.tracks }).distinctBy { it.key }
        val remote = ((home as? Load.Ready)?.data?.flatMap { s -> s.cards.filterIsInstance<SongCard>().map { it.track } }.orEmpty() +
            similar?.tracks.orEmpty()).distinctBy { it.key }
        val source = if (pool.size >= 5) pool else (pool + remote).distinctBy { it.key }
        if (source.isEmpty()) actions.message("Nothing to mix yet - play or search for something first") else vm.playList(source.shuffled().take(30))
    }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "header") { ScreenHeader("Home", onSettings) }

        item(key = "hero") { RandomHero(onRoll = ::roll) }

        if (recent.isNotEmpty()) {
            item(key = "recent") {
                Column {
                    SectionTitle("Recently played")
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(recent, key = { it.key }) { t ->
                            MediaCard(t.title, t.artist, t.artworkUrl, onClick = { vm.play(t) })
                        }
                    }
                }
            }
        }

        similar?.let { sim ->
            item(key = "similar") {
                Column {
                    SectionTitle(sim.title)
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(sim.tracks, key = { it.key }) { t ->
                            MediaCard(t.title, t.artist, t.artworkUrl, onClick = { vm.play(t) })
                        }
                    }
                }
            }
        }

        when (val h = home) {
            is Load.Loading -> item(key = "loading") { LoadingBox() }
            is Load.Error -> item(key = "error") {
                Box(Modifier.padding(top = 16.dp)) {
                    ErrorCard("Couldn't load suggestions - ${h.message}", onRetry = { browse.loadHome(force = true) })
                }
            }
            is Load.Ready -> itemsIndexed(
                h.data,
                key = { i, section -> "shelf:$i:${section.title}" },
                contentType = { _, _ -> "shelf" },
            ) { _, section ->
              Column {
                SectionTitle(section.title)
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(section.cards) { card ->
                        when (card) {
                            is SongCard -> MediaCard(
                                card.track.title, card.track.artist, card.track.artworkUrl,
                                onClick = { vm.play(card.track) },
                            )
                            is LinkCard -> MediaCard(
                                card.title, card.subtitle, card.imageUrl,
                                round = card.kind == LinkKind.Artist,
                                onClick = {
                                    if (card.kind == LinkKind.Artist) actions.openArtist(card.id, card.title)
                                    else actions.openCollection(card.kind, card.id, card.title)
                                },
                            )
                        }
                    }
                }
              }
            }
        }

        if (home is Load.Ready) {
            item(key = "refresh") {
                TextButton(
                    onClick = { browse.loadHome(force = true) },
                    enabled = !refreshing,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(if (refreshing) "Refreshing..." else "Refresh suggestions")
                }
            }
        }
    }
}

@Composable
private fun RandomHero(onRoll: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .padding(horizontal = 20.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(listOf(c.primaryContainer, c.tertiaryContainer))),
    ) {
        Icon(
            Icons.Rounded.Casino,
            contentDescription = null,
            tint = c.onPrimaryContainer,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 20.dp)
                .size(110.dp)
                .alpha(0.25f),
        )
        Column(Modifier.padding(24.dp)) {
            Text("Feeling lucky?", style = MaterialTheme.typography.labelLarge, color = c.onPrimaryContainer.copy(alpha = 0.8f))
            Text(
                "Random mix",
                style = MaterialTheme.typography.headlineMedium,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                color = c.onPrimaryContainer,
            )
            Spacer(Modifier.height(14.dp))
            FilledTonalButton(onClick = onRoll) {
                Icon(Icons.Rounded.Casino, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Roll")
            }
        }
    }
}
