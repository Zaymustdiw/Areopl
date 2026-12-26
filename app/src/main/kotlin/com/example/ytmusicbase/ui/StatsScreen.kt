package com.example.ytmusicbase.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ytmusicbase.MusicApp
import com.example.ytmusicbase.data.HistoryEntry

private data class ArtistStat(val key: String, val name: String, val id: String?, val plays: Int)

@Composable
fun StatsScreen(vm: MainViewModel, onSettings: () -> Unit) {
    val container = (LocalContext.current.applicationContext as MusicApp).container
    val actions = LocalActions.current
    val history by container.library.history.collectAsStateWithLifecycle()
    val highlight by vm.highlight.collectAsStateWithLifecycle()

    val topSongs = remember(history) {
        history.sortedWith(compareByDescending<HistoryEntry> { it.plays }.thenByDescending { it.lastPlayed }).take(10)
    }
    val artists = remember(history) {
        history.groupBy { it.track.artistId ?: it.track.artist.substringBefore(',').trim().lowercase() }
            .map { (key, list) ->
                val first = list.first().track
                ArtistStat(key, first.artist.substringBefore(',').trim().ifBlank { first.sourceName }, first.artistId, list.sumOf { it.plays })
            }
            .sortedByDescending { it.plays }
    }
    val totalPlays = remember(history) { history.sumOf { it.plays } }
    val totalMs = remember(history) { history.sumOf { it.plays * it.track.durationMs } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "header") { ScreenHeader("Stats", onSettings) }

        if (history.isEmpty()) {
            item(key = "empty") {
                EmptyState("No stats yet", "Listen to a few songs and your top songs and artists will appear here")
            }
            return@LazyColumn
        }

        item(key = "time") {
            Surface(
                modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Column(Modifier.padding(22.dp)) {
                    Text("You've listened for", style = MaterialTheme.typography.titleMedium)
                    Text(
                        formatListening(totalMs),
                        style = MaterialTheme.typography.displayMedium,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "${history.size} songs  -  ${artists.size} artists  -  $totalPlays plays",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item(key = "donut") {
            Surface(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp).fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Column(Modifier.padding(22.dp)) {
                    Text("Top artist", style = MaterialTheme.typography.titleMedium)
                    Text(
                        artists.first().name,
                        style = MaterialTheme.typography.headlineMedium,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(16.dp))
                    ArtistDonut(artists.map { it.name to it.plays }, totalPlays)
                }
            }
        }

        item(key = "songs-title") {
            Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("Top songs", Modifier.weight(1f))
                FilledTonalButton(onClick = { vm.playList(topSongs.map { it.track }) }) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Replay")
                }
            }
        }
        itemsIndexed(topSongs, key = { _, h -> "s:" + h.track.key }, contentType = { _, _ -> "track" }) { i, h ->
            val current = h.track.key == highlight.key
            TrackRow(
                track = h.track,
                current = current,
                playing = current && highlight.playing,
                onClick = { vm.playList(topSongs.map { it.track }, i) },
                onPlayNext = { vm.playNext(h.track) },
                onAddToQueue = { vm.addToQueue(h.track) },
                rank = i + 1,
                trailingText = "${h.plays}x",
            )
        }

        item(key = "artists-title") { SectionTitle("Top artists") }
        itemsIndexed(artists.take(8), key = { _, a -> "a:" + a.key }) { i, a ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = a.id != null) { actions.openArtist(a.id!!, a.name) }
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${i + 1}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(30.dp))
                Text(a.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${a.plays} plays", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (a.id != null) Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun formatListening(ms: Long): String {
    val totalMin = ms / 60_000
    val h = totalMin / 60
    val m = totalMin % 60
    return if (h > 0) "${h}h:${m.toString().padStart(2, '0')}m" else "${m}m"
}

@Composable
private fun ArtistDonut(artists: List<Pair<String, Int>>, total: Int) {
    val c = MaterialTheme.colorScheme
    val colors = listOf(c.primary, c.tertiary, c.secondary, c.primaryContainer, c.tertiaryContainer)
    val top = artists.take(5)
    val other = total - top.sumOf { it.second }
    val slices = top + if (other > 0) listOf("Other" to other) else emptyList()
    val sliceColors = colors.take(top.size) + c.outlineVariant

    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(120.dp)) {
            val stroke = 22.dp.toPx()
            val inset = stroke / 2
            var start = -90f
            slices.forEachIndexed { i, (_, plays) ->
                val sweep = 360f * plays / total.coerceAtLeast(1)
                drawArc(
                    color = sliceColors[i.coerceAtMost(sliceColors.lastIndex)],
                    startAngle = start,
                    sweepAngle = (sweep - 2f).coerceAtLeast(1f),
                    useCenter = false,
                    topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                    size = Size(size.width - stroke, size.height - stroke),
                    style = Stroke(width = stroke, cap = StrokeCap.Butt),
                )
                start += sweep
            }
        }
        Spacer(Modifier.width(20.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            slices.forEachIndexed { i, (name, plays) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(sliceColors[i.coerceAtMost(sliceColors.lastIndex)]))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "$name  ${plays * 100 / total.coerceAtLeast(1)}%",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
