package com.example.ytmusicbase.ui

import android.app.Application
import android.content.ComponentName
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.ytmusicbase.MusicApp
import com.example.ytmusicbase.data.safeMessage
import com.example.ytmusicbase.data.scrubUrls
import com.example.ytmusicbase.playback.PlaybackService
import com.example.ytmusicbase.modules.Track
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import com.example.ytmusicbase.modules.TrackRef
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class NowPlaying(
    val id: String,
    val title: String,
    val artist: String,
    val artworkUrl: String?,
    val sourceLabel: String = "",
    val quality: String? = null,
    val notice: String? = null,
)

data class QueueItem(
    val key: String,
    val title: String,
    val artist: String,
    val artworkUrl: String?,
)

data class UiState(
    val query: String = "",
    val searching: Boolean = false,
    val hasSearched: Boolean = false,
    val searchError: String? = null,
    val results: List<Track> = emptyList(),
    val warnings: List<String> = emptyList(),

    val nowPlaying: NowPlaying? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val playbackError: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,

    val queue: List<QueueItem> = emptyList(),
    val queueIndex: Int = -1,
    val autoplay: Boolean = true,
    val loadingSimilar: Boolean = false,
    val similarError: String? = null,
)

/** Rewrites a Google image URL ("...=w226-h226-...") to the requested square size. */
fun String.withImageSize(px: Int): String =
    replace(Regex("=w\\d+-h\\d+"), "=w$px-h$px")

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val container = getApplication<MusicApp>().container

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var controller: MediaController? = null
    private var pendingPlay: Pair<Track, List<Track>>? = null
    private var queueDurations: Map<String, Long> = emptyMap()
    private var searchJob: Job? = null
    private var radioJob: Job? = null
    private val prefs = application.getSharedPreferences("player", android.content.Context.MODE_PRIVATE)

    private val controllerFuture = MediaController.Builder(
        application,
        SessionToken(application, ComponentName(application, PlaybackService::class.java)),
    ).buildAsync()

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refreshFromPlayer()

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            _state.update { it.copy(playbackError = null) }
            topUpSimilar()
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) = refreshQueue()

        override fun onPlayerError(error: PlaybackException) {
            val detail = (error.cause?.message ?: error.message).orEmpty().scrubUrls().take(160)
            _state.update {
                it.copy(playbackError = "${error.errorCodeName}${if (detail.isNotEmpty()) ": $detail" else ""}")
            }
        }
    }

    init {
        _state.update { it.copy(autoplay = prefs.getBoolean("autoplay", true)) }
        controllerFuture.addListener(
            {
                try {
                    val connected = controllerFuture.get()
                    controller = connected
                    connected.addListener(playerListener)
                    refreshQueue()
                    val pending = pendingPlay
                    if (pending != null) {
                        pendingPlay = null
                        play(pending.first, pending.second)
                    } else {
                        refreshFromPlayer()
                    }
                } catch (e: Exception) {
                    _state.update { it.copy(playbackError = "Player service unavailable: ${e.safeMessage()}") }
                }
            },
            ContextCompat.getMainExecutor(application),
        )

        // Re-publish now-playing when a fallback notice appears or clears.
        viewModelScope.launch {
            container.registry.notices.collect { refreshFromPlayer() }
        }

        // Position ticks only matter while audio is actually playing.
        viewModelScope.launch {
            while (isActive) {
                delay(500)
                val c = controller ?: continue
                if (c.isPlaying) refreshFromPlayer()
            }
        }
    }

    fun onQueryChange(value: String) = _state.update { it.copy(query = value) }

    fun searchFor(query: String) {
        onQueryChange(query)
        search()
    }

    fun search() {
        val query = _state.value.query.trim()
        if (query.isEmpty()) return
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _state.update { it.copy(searching = true, searchError = null) }
            try {
                val outcome = container.registry.search(query)
                _state.update {
                    it.copy(
                        results = outcome.tracks,
                        warnings = outcome.warnings,
                        searching = false,
                        hasSearched = true,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        results = emptyList(),
                        warnings = emptyList(),
                        searching = false,
                        hasSearched = true,
                        searchError = "Search failed - ${e.safeMessage()}",
                    )
                }
            }
        }
    }

    fun clearQuery() = _state.update {
        it.copy(query = "", results = emptyList(), warnings = emptyList(), hasSearched = false, searchError = null)
    }

    /** Plays [song] and queues the rest of [queue] (the current results) around it. */
    fun play(song: Track, queue: List<Track> = _state.value.results) {
        val c = controller
        if (c == null) {
            pendingPlay = song to queue
            return
        }
        val autoplay = _state.value.autoplay
        // With autoplay on, the queue starts with just this song and similar ones are appended.
        val list = if (!autoplay && queue.any { it.key == song.key }) queue else listOf(song)
        queueDurations = list.associate { it.key to it.durationMs }
        radioJob?.cancel()
        val items = list.map(::toMediaItem)
        c.setMediaItems(items, list.indexOfFirst { it.key == song.key }, C.TIME_UNSET)
        _state.update { it.copy(playbackError = null) }
        c.prepare()
        c.play()
        if (autoplay) loadSimilar(song.ref())
    }

    private fun loadSimilar(seed: TrackRef) {
        radioJob?.cancel()
        radioJob = viewModelScope.launch {
            _state.update { it.copy(loadingSimilar = true, similarError = null) }
            try {
                val similar = container.registry.similarTo(seed)
                val c = controller ?: return@launch
                val existing = (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId }.toSet()
                val fresh = similar.filter { it.key !in existing && it.key != seed.key }.take(25)
                if (fresh.isNotEmpty()) {
                    queueDurations = queueDurations + fresh.associate { it.key to it.durationMs }
                    c.addMediaItems(fresh.map(::toMediaItem))
                } else if (similar.isEmpty()) {
                    _state.update { it.copy(similarError = "No similar songs found") }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(similarError = "Couldn't load similar songs - ${e.safeMessage()}") }
            } finally {
                if (radioJob === currentCoroutineContext()[Job]) {
                    _state.update { it.copy(loadingSimilar = false) }
                }
            }
        }
    }

    /** Keeps the queue from running dry: when 2 or fewer songs remain, fetch more like the last one. */
    private fun topUpSimilar() {
        val c = controller ?: return
        if (!_state.value.autoplay || radioJob?.isActive == true || c.mediaItemCount == 0) return
        if (c.mediaItemCount - c.currentMediaItemIndex > 3) return
        val uri = c.getMediaItemAt(c.mediaItemCount - 1).localConfiguration?.uri ?: return
        loadSimilar(TrackRef.parse(uri) ?: return)
    }

    fun toggleAutoplay() {
        val on = !_state.value.autoplay
        prefs.edit().putBoolean("autoplay", on).apply()
        _state.update { it.copy(autoplay = on, similarError = null) }
        if (on) {
            val c = controller ?: return
            val uri = c.currentMediaItem?.localConfiguration?.uri ?: return
            loadSimilar(TrackRef.parse(uri) ?: return)
        } else {
            radioJob?.cancel()
            _state.update { it.copy(loadingSimilar = false) }
        }
    }

    // ---- queue ----------------------------------------------------------------------------

    fun playNext(track: Track) = enqueue(track, next = true)

    fun addToQueue(track: Track) = enqueue(track, next = false)

    private fun enqueue(track: Track, next: Boolean) {
        val c = controller ?: return
        queueDurations = queueDurations + (track.key to track.durationMs)
        if (c.mediaItemCount == 0) {
            play(track, listOf(track))
            return
        }
        val item = toMediaItem(track)
        if (next) c.addMediaItem(c.currentMediaItemIndex + 1, item) else c.addMediaItem(item)
    }

    fun playQueueItem(index: Int) {
        val c = controller ?: return
        if (index !in 0 until c.mediaItemCount) return
        c.seekTo(index, 0L)
        c.prepare()
        c.play()
    }

    fun removeQueueItem(index: Int) {
        val c = controller ?: return
        if (index in 0 until c.mediaItemCount) c.removeMediaItem(index)
    }

    fun moveQueueItem(from: Int, to: Int) {
        val c = controller ?: return
        if (from in 0 until c.mediaItemCount && to in 0 until c.mediaItemCount) c.moveMediaItem(from, to)
    }

    private fun refreshQueue() {
        val c = controller ?: return
        val items = (0 until c.mediaItemCount).map { i ->
            val m = c.getMediaItemAt(i)
            QueueItem(
                key = m.mediaId,
                title = m.mediaMetadata.title?.toString().orEmpty(),
                artist = m.mediaMetadata.artist?.toString().orEmpty(),
                artworkUrl = m.mediaMetadata.artworkUri?.toString(),
            )
        }
        _state.update { it.copy(queue = items, queueIndex = c.currentMediaItemIndex) }
    }

    private fun toMediaItem(song: Track): MediaItem =
        MediaItem.Builder()
            .setMediaId(song.key)
            // Placeholder: PlaybackService's resolver swaps in the real location when it loads.
            .setUri(song.ref().toUri())
            .setMimeType(song.mimeHint)
            .setCustomCacheKey(song.key)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(song.artist.ifBlank { song.sourceName })
                    .setArtworkUri(song.artworkUrl?.let { Uri.parse(it) })
                    .build(),
            )
            .build()

    fun togglePlayPause() {
        val c = controller ?: return
        if (c.isPlaying) {
            c.pause()
            return
        }
        _state.update { it.copy(playbackError = null) }
        when (c.playbackState) {
            Player.STATE_ENDED -> c.seekTo(0, 0L)
            Player.STATE_IDLE -> c.prepare() // e.g. after an error; re-runs stream extraction
        }
        c.play()
    }

    fun next() {
        controller?.seekToNext()
    }

    fun previous() {
        controller?.seekToPrevious()
    }

    fun toggleShuffle() {
        val c = controller ?: return
        c.shuffleModeEnabled = !c.shuffleModeEnabled
    }

    fun cycleRepeat() {
        val c = controller ?: return
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs)
        _state.update { it.copy(positionMs = positionMs) }
    }

    private fun refreshFromPlayer() {
        val c = controller ?: return
        val item = c.currentMediaItem
        val now = item?.let {
            NowPlaying(
                id = it.mediaId,
                title = it.mediaMetadata.title?.toString().orEmpty(),
                artist = it.mediaMetadata.artist?.toString().orEmpty(),
                artworkUrl = it.mediaMetadata.artworkUri?.toString(),
                sourceLabel = container.registry.byId(it.mediaId.substringBefore(':'))?.displayName.orEmpty(),
                quality = audioFormatLabel(c.currentTracks),
                notice = container.registry.notices.value[it.mediaId],
            )
        }
        val playerDuration = c.duration.takeIf { it != C.TIME_UNSET && it > 0 }
        val fallbackDuration = item?.let { queueDurations[it.mediaId] } ?: 0L
        _state.update {
            it.copy(
                nowPlaying = now,
                isPlaying = c.isPlaying,
                isBuffering = c.playbackState == Player.STATE_BUFFERING,
                positionMs = c.currentPosition.coerceAtLeast(0L),
                durationMs = playerDuration ?: fallbackDuration,
                shuffle = c.shuffleModeEnabled,
                repeatMode = c.repeatMode,
                hasNext = c.hasNextMediaItem(),
                hasPrevious = c.hasPreviousMediaItem(),
                queueIndex = c.currentMediaItemIndex,
            )
        }
    }

    override fun onCleared() {
        searchJob?.cancel()
        radioJob?.cancel()
        controller?.removeListener(playerListener)
        MediaController.releaseFuture(controllerFuture)
        controller = null
        super.onCleared()
    }
}
