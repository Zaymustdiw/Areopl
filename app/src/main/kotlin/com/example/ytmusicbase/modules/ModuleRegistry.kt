package com.example.ytmusicbase.modules

import android.util.Log
import com.example.ytmusicbase.data.StreamUnavailableException
import com.example.ytmusicbase.data.isConnectivityProblem
import com.example.ytmusicbase.data.safeMessage
import java.io.IOException
import java.net.ConnectException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class SearchOutcome(val tracks: List<Track>, val warnings: List<String>)

class ModuleRegistry(
    val subsonic: SubsonicModule,
    val local: LocalFilesModule,
    val youtube: YouTubeModule,
) {
    /** Private sources first, YouTube Music last. */
    val all: List<AudioSourceModule> = listOf(subsonic, local, youtube)

    fun byId(id: String): AudioSourceModule? = all.firstOrNull { it.id == id }

    private val _notices = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Track key -> "played from YouTube Music instead" style notice. */
    val notices: StateFlow<Map<String, String>> = _notices.asStateFlow()

    private val fallbackIds = ConcurrentHashMap<String, String>()

    /** Searches every enabled module in parallel. A failing module becomes a warning, not an error. */
    suspend fun search(query: String): SearchOutcome = coroutineScope {
        val active = all.filter { it.isEnabled }
        val parts = active.map { module ->
            async {
                try {
                    Result.success(module.searchTracks(query))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
        }.awaitAll()

        val tracks = ArrayList<Track>()
        val warnings = ArrayList<String>()
        active.zip(parts).forEach { (module, result) ->
            result.fold(
                onSuccess = { tracks += it },
                onFailure = { warnings += "${module.displayName}: ${it.safeMessage()}" },
            )
        }
        if (tracks.isEmpty() && warnings.size == active.size && warnings.isNotEmpty()) {
            throw IOException(warnings.joinToString("; "))
        }
        SearchOutcome(tracks.distinctBy { it.key }, warnings)
    }

    /**
     * Resolves via the track's own module; if that throws, finds the same song on YouTube Music
     * and plays that instead. YouTube tracks have nothing to fall back to and simply fail.
     */
    suspend fun resolveWithFallback(ref: TrackRef): ResolvedStream {
        val module = byId(ref.sourceId) ?: throw IOException("Unknown source '${ref.sourceId}'")
        var reason = ""
        try {
            return module.resolveStream(ref.id).also { clearNotice(ref.key) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (module === youtube) throw e
            reason = e.safeMessage()
        }

        val match = try {
            youtube.findMatch(ref)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = "${module.displayName} failed ($reason); YouTube Music lookup failed too"
            throw if (e.isConnectivityProblem()) ConnectException(message) else IOException(message)
        } ?: throw StreamUnavailableException("${module.displayName} failed ($reason); no YouTube Music match found")

        val stream = youtube.resolveStream(match.id)
        fallbackIds[ref.key] = match.id
        _notices.update { it + (ref.key to "${module.displayName} unavailable - playing from YouTube Music") }
        Log.w(TAG, "Fallback to YouTube Music for source=${ref.sourceId}: $reason")
        return stream
    }

    /** Songs similar to [ref], from YouTube Music's radio (other sources are matched there first). */
    suspend fun similarTo(ref: TrackRef): List<Track> {
        val ytId = if (ref.sourceId == YouTubeModule.ID) ref.id else youtube.findMatch(ref)?.id
        return if (ytId == null) emptyList() else youtube.radio(ytId)
    }

    fun invalidate(key: String) {
        val source = key.substringBefore(':')
        val id = key.substringAfter(':', "")
        if (id.isEmpty()) return
        byId(source)?.invalidate(id)
        fallbackIds.remove(key)?.let(youtube::invalidate)
    }

    private fun clearNotice(key: String) {
        fallbackIds.remove(key)
        _notices.update { if (key in it) it - key else it }
    }

    private companion object {
        const val TAG = "ModuleRegistry"
    }
}
