package com.example.ytmusicbase.modules

import com.example.ytmusicbase.data.StreamRepository
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.pages.SearchFilter
import com.metrolist.innertubex.pages.SongItem
import com.metrolist.innertubex.pages.searchPage
import com.metrolist.innertubex.pages.watchQueue
import java.io.IOException
import java.net.URI
import kotlin.math.abs

/** The built-in source and the fallback for every other module. Always enabled. */
class YouTubeModule(
    private val innerTube: InnerTube,
    private val streams: StreamRepository,
) : AudioSourceModule {

    override val id = ID
    override val displayName = NAME
    override val isEnabled = true

    override suspend fun searchTracks(query: String): List<Track> =
        innerTube.searchPage(query, SearchFilter.SONGS).items
            .filterIsInstance<SongItem>()
            .distinctBy { it.id }
            .map(::toTrack)

    /** YouTube Music's automix radio for a song: similar songs, seed first. */
    suspend fun radio(videoId: String): List<Track> =
        innerTube.watchQueue(videoId = videoId, playlistId = "RDAMVM$videoId").items.items
            .distinctBy { it.id }
            .map(::toTrack)

    private fun toTrack(song: SongItem) = Track(
        sourceId = ID,
        sourceName = NAME,
        id = song.id,
        title = song.title,
        artist = song.artists.joinToString(", ") { it.name },
        durationMs = (song.durationSeconds ?: 0) * 1000L,
        artworkUrl = song.thumbnail?.replace(Regex("=w\\d+-h\\d+"), "=w544-h544"),
    )

    override suspend fun resolveStream(trackId: String): ResolvedStream {
        val s = streams.get(trackId)
        if (!isAllowedMediaUrl(s.audioUrl)) throw IOException("Resolved stream URL was rejected")

        // Range / Accept-Encoding are set by the data source, never forwarded from the stream.
        val headers = s.headers.filterKeys {
            !it.equals("Range", ignoreCase = true) && !it.equals("Accept-Encoding", ignoreCase = true)
        }
        val chunk = if (s.requireBoundedRange || s.useRangeChunks) {
            s.rangeChunkSizeBytes
                .takeIf { it > 0 }
                ?.coerceIn(MIN_CHUNK_BYTES, MAX_CHUNK_BYTES)
                ?: DEFAULT_CHUNK_BYTES
        } else {
            null
        }
        return ResolvedStream(
            url = s.audioUrl,
            headers = headers,
            totalLength = s.contentLengthBytes?.takeIf { it > 0 },
            rangeChunkBytes = chunk,
        )
    }

    override fun invalidate(trackId: String) = streams.invalidate(trackId)

    /** Best YouTube Music match for a track from another source, or null. */
    suspend fun findMatch(ref: TrackRef): Track? {
        if (ref.title.isBlank()) return null
        val wanted = normalize(ref.title)
        if (wanted.isEmpty()) return null
        val candidates = searchTracks("${ref.title} ${ref.artist}".trim())
        return candidates
            .filter { c ->
                val got = normalize(c.title)
                got.isNotEmpty() && (got.contains(wanted) || wanted.contains(got)) &&
                    (ref.durationMs <= 0 || c.durationMs <= 0 ||
                        abs(c.durationMs - ref.durationMs) <= DURATION_TOLERANCE_MS)
            }
            .minByOrNull { c ->
                if (ref.durationMs > 0 && c.durationMs > 0) abs(c.durationMs - ref.durationMs) else 0L
            }
    }

    override suspend fun testConnection(): ModuleHealthResult = runHealthCheck(
        search = { searchTracks("music") },
        stream = { track ->
            resolveStream(track.id)
            "Stream resolved"
        },
    )

    private fun normalize(s: String): String =
        s.lowercase().replace(Regex("\\(.*?\\)|\\[.*?]"), " ").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    companion object {
        const val ID = "ytm"
        const val NAME = "YouTube Music"
        private const val MIN_CHUNK_BYTES = 64L * 1024
        private const val MAX_CHUNK_BYTES = 1024L * 1024
        private const val DEFAULT_CHUNK_BYTES = 512L * 1024
        private const val DURATION_TOLERANCE_MS = 7_000L
    }
}

/** Same rule InnerTubeX's harness applies: https, port 443, YouTube/googlevideo host, /videoplayback. */
internal fun isAllowedMediaUrl(url: String): Boolean =
    try {
        val uri = URI(url)
        val host = uri.host?.lowercase()
        host != null &&
            uri.scheme == "https" &&
            (uri.port == -1 || uri.port == 443) &&
            uri.rawUserInfo == null &&
            (
                host == "googlevideo.com" || host.endsWith(".googlevideo.com") ||
                    host == "youtube.com" || host.endsWith(".youtube.com")
                ) &&
            uri.rawPath == "/videoplayback"
    } catch (_: Exception) {
        false
    }
