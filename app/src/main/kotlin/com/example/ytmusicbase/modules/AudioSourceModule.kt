package com.example.ytmusicbase.modules

import android.net.Uri
import androidx.compose.runtime.Immutable
import com.example.ytmusicbase.data.safeMessage
import kotlinx.coroutines.CancellationException

/** A playable track from any source. [key] is globally unique and doubles as the MediaItem id. */
@Immutable
data class Track(
    val sourceId: String,
    val sourceName: String,
    val id: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val artworkUrl: String?,
    /** Short container label for the list, e.g. "FLAC". Only a hint; the player shows the real one. */
    val formatHint: String? = null,
    val mimeHint: String? = null,
    /** YouTube Music channel id of the main artist, when known (opens the artist profile). */
    val artistId: String? = null,
) {
    val key: String get() = "$sourceId:$id"

    fun ref() = TrackRef(sourceId, id, title, artist, durationMs, artistId)
}

/**
 * What the player needs to (re)resolve a track later. Encoded in the placeholder MediaItem URI
 * `track://<sourceId>/<id>?t=&a=&d=` so the title/artist survive for the fallback match.
 */
data class TrackRef(
    val sourceId: String,
    val id: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val artistId: String? = null,
) {
    val key: String get() = "$sourceId:$id"

    fun toUri(): Uri = Uri.Builder()
        .scheme("track")
        .authority(sourceId)
        .appendPath(id)
        .appendQueryParameter("t", title)
        .appendQueryParameter("a", artist)
        .appendQueryParameter("d", durationMs.toString())
        .apply { if (artistId != null) appendQueryParameter("ai", artistId) }
        .build()

    companion object {
        fun parse(uri: Uri): TrackRef? {
            if (uri.scheme != "track") return null
            val source = uri.authority ?: return null
            val id = uri.pathSegments.firstOrNull() ?: return null
            return TrackRef(
                sourceId = source,
                id = id,
                title = uri.getQueryParameter("t").orEmpty(),
                artist = uri.getQueryParameter("a").orEmpty(),
                durationMs = uri.getQueryParameter("d")?.toLongOrNull() ?: 0L,
                artistId = uri.getQueryParameter("ai"),
            )
        }
    }
}

/**
 * A resolved, playable location. Deliberately NOT a data class: no toString, so a URL carrying
 * credentials or signatures can't leak through string templates or logs.
 */
class ResolvedStream(
    /** https:// or http:// URL, or a content:// URI for local files. */
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val totalLength: Long? = null,
    /** Non-null = read through bounded Range chunks of this many bytes (YouTube only). */
    val rangeChunkBytes: Long? = null,
)

data class StepResult(val ok: Boolean, val detail: String)

data class ModuleHealthResult(val search: StepResult, val stream: StepResult)

/** One music source. Implementations throw on failure; the registry decides about fallback. */
interface AudioSourceModule {
    val id: String
    val displayName: String
    val isEnabled: Boolean

    suspend fun searchTracks(query: String): List<Track>

    /** Returns something ExoPlayer can open for [trackId], or throws. */
    suspend fun resolveStream(trackId: String): ResolvedStream

    /** Independent Search and Stream checks; works even if the module is switched off. */
    suspend fun testConnection(): ModuleHealthResult

    /** Forget anything cached for [trackId] (called after a playback error). */
    fun invalidate(trackId: String) {}
}

/** Shared two-step health check: search, then try to resolve the first result. */
internal suspend fun runHealthCheck(
    search: suspend () -> List<Track>,
    stream: suspend (Track) -> String,
): ModuleHealthResult {
    val tracks = try {
        search()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return ModuleHealthResult(
            StepResult(false, e.safeMessage()),
            StepResult(false, "Skipped (search failed)"),
        )
    }
    val searchStep = StepResult(true, "${tracks.size} result(s)")
    if (tracks.isEmpty()) {
        return ModuleHealthResult(searchStep, StepResult(false, "Skipped (no track to try)"))
    }
    val streamStep = try {
        StepResult(true, stream(tracks.first()))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        StepResult(false, e.safeMessage())
    }
    return ModuleHealthResult(searchStep, streamStep)
}
