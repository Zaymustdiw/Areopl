package com.example.ytmusicbase.data

import android.content.Context
import androidx.compose.runtime.Immutable
import com.example.ytmusicbase.modules.Track
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

@Immutable
data class Playlist(
    val id: String,
    val name: String,
    val tracks: List<Track>,
    val createdAt: Long,
)

@Immutable
data class HistoryEntry(
    val track: Track,
    val plays: Int,
    val lastPlayed: Long,
)

/**
 * User playlists and play history, stored as small JSON files in app-private storage.
 * Reads and writes happen off the main thread; writes are debounced.
 */
class LibraryStore(context: Context, scope: CoroutineScope) {

    private val playlistFile = File(context.filesDir, "playlists.json")
    private val historyFile = File(context.filesDir, "history.json")

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    private val _history = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val history: StateFlow<List<HistoryEntry>> = _history.asStateFlow()

    private val saveSignal = Channel<Unit>(Channel.CONFLATED)
    private val loaded = CompletableDeferred<Unit>()

    init {
        // One coroutine reads the files and then writes them, so nothing is written before it has
        // been read. Anything added in the meantime is merged into what was on disk.
        scope.launch(Dispatchers.IO) {
            val storedPlaylists = loadPlaylists()
            val storedHistory = loadHistory()
            _playlists.update { added -> storedPlaylists + added.filter { a -> storedPlaylists.none { it.id == a.id } } }
            _history.update { recent -> merge(storedHistory, recent) }
            loaded.complete(Unit)
            for (signal in saveSignal) {
                delay(400)
                writeAll()
            }
        }
    }

    /** Suspends until the files on disk have been read. */
    suspend fun awaitLoaded() {
        loaded.await()
    }

    private fun merge(stored: List<HistoryEntry>, recent: List<HistoryEntry>): List<HistoryEntry> {
        if (recent.isEmpty()) return stored
        val before = stored.associateBy { it.track.key }
        val updated = recent.map { r -> before[r.track.key]?.let { r.copy(plays = r.plays + it.plays) } ?: r }
        val keys = updated.mapTo(HashSet()) { it.track.key }
        return updated + stored.filter { it.track.key !in keys }
    }

    // ---- playlists ------------------------------------------------------------------------

    fun createPlaylist(name: String, first: Track? = null): String {
        val id = UUID.randomUUID().toString()
        val p = Playlist(id, name.trim().ifEmpty { "New playlist" }, listOfNotNull(first), System.currentTimeMillis())
        _playlists.update { it + p }
        changed()
        return id
    }

    fun renamePlaylist(id: String, name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        mutate(id) { it.copy(name = n) }
    }

    fun deletePlaylist(id: String) {
        _playlists.update { list -> list.filter { it.id != id } }
        changed()
    }

    /** Returns false if the track is already in the playlist. */
    fun addToPlaylist(id: String, track: Track): Boolean {
        val p = _playlists.value.firstOrNull { it.id == id } ?: return false
        if (p.tracks.any { it.key == track.key }) return false
        mutate(id) { it.copy(tracks = it.tracks + track) }
        return true
    }

    fun removeFromPlaylist(id: String, index: Int) =
        mutate(id) { p -> if (index in p.tracks.indices) p.copy(tracks = p.tracks.filterIndexed { i, _ -> i != index }) else p }

    fun moveInPlaylist(id: String, from: Int, to: Int) = mutate(id) { p ->
        if (from !in p.tracks.indices || to !in p.tracks.indices) {
            p
        } else {
            val list = p.tracks.toMutableList()
            list.add(to, list.removeAt(from))
            p.copy(tracks = list)
        }
    }

    private fun mutate(id: String, block: (Playlist) -> Playlist) {
        _playlists.update { list -> list.map { if (it.id == id) block(it) else it } }
        changed()
    }

    // ---- history --------------------------------------------------------------------------

    fun recordPlay(track: Track) {
        val now = System.currentTimeMillis()
        _history.update { list ->
            val existing = list.firstOrNull { it.track.key == track.key }
            val updated = HistoryEntry(track, (existing?.plays ?: 0) + 1, now)
            val merged = listOf(updated) + list.filter { it.track.key != track.key }
            if (merged.size <= MAX_HISTORY) {
                merged
            } else {
                merged.sortedWith(compareByDescending<HistoryEntry> { it.plays }.thenByDescending { it.lastPlayed })
                    .take(MAX_HISTORY)
            }
        }
        changed()
    }

    fun clearHistory() {
        _history.value = emptyList()
        changed()
    }

    // ---- persistence ----------------------------------------------------------------------

    private fun changed() {
        saveSignal.trySend(Unit)
    }

    private fun writeAll() {
        writeAtomically(
            playlistFile,
            JSONArray().also { arr ->
                _playlists.value.forEach { p ->
                    arr.put(
                        JSONObject()
                            .put("id", p.id)
                            .put("name", p.name)
                            .put("created", p.createdAt)
                            .put("tracks", JSONArray().also { t -> p.tracks.forEach { t.put(it.toJson()) } }),
                    )
                }
            }.toString(),
        )
        writeAtomically(
            historyFile,
            JSONArray().also { arr ->
                _history.value.forEach { h ->
                    arr.put(
                        JSONObject()
                            .put("track", h.track.toJson())
                            .put("plays", h.plays)
                            .put("last", h.lastPlayed),
                    )
                }
            }.toString(),
        )
    }

    private fun writeAtomically(file: File, text: String) {
        try {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                file.writeText(text)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Best effort: the in-memory state stays correct and the next change retries.
        }
    }

    private fun loadPlaylists(): List<Playlist> = try {
        val arr = JSONArray(playlistFile.takeIf { it.exists() }?.readText() ?: "[]")
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val tracks = o.optJSONArray("tracks")?.let { t ->
                (0 until t.length()).mapNotNull { j -> t.optJSONObject(j)?.let(::trackFromJson) }
            }.orEmpty()
            Playlist(o.optString("id"), o.optString("name"), tracks, o.optLong("created"))
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun loadHistory(): List<HistoryEntry> = try {
        val arr = JSONArray(historyFile.takeIf { it.exists() }?.readText() ?: "[]")
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val track = o.optJSONObject("track")?.let(::trackFromJson) ?: return@mapNotNull null
            HistoryEntry(track, o.optInt("plays", 1), o.optLong("last"))
        }
    } catch (_: Exception) {
        emptyList()
    }

    private companion object {
        const val MAX_HISTORY = 400
    }
}

internal fun Track.toJson(): JSONObject = JSONObject()
    .put("s", sourceId).put("sn", sourceName).put("i", id).put("t", title).put("a", artist)
    .put("d", durationMs)
    .put("art", artworkUrl ?: JSONObject.NULL)
    .put("f", formatHint ?: JSONObject.NULL)
    .put("m", mimeHint ?: JSONObject.NULL)
    .put("ai", artistId ?: JSONObject.NULL)

internal fun trackFromJson(o: JSONObject): Track? {
    val id = o.optString("i")
    val source = o.optString("s")
    if (id.isEmpty() || source.isEmpty()) return null
    fun str(k: String): String? = if (o.isNull(k)) null else o.optString(k).takeIf { it.isNotEmpty() }
    return Track(
        sourceId = source,
        sourceName = o.optString("sn"),
        id = id,
        title = o.optString("t"),
        artist = o.optString("a"),
        durationMs = o.optLong("d"),
        artworkUrl = str("art"),
        formatHint = str("f"),
        mimeHint = str("m"),
        artistId = str("ai"),
    )
}
