package com.example.ytmusicbase.ui

import android.app.Application
import android.content.ComponentName
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.ytmusicbase.MusicApp
import com.example.ytmusicbase.data.safeMessage
import com.example.ytmusicbase.data.scrubUrls
import com.example.ytmusicbase.modules.Track
import com.example.ytmusicbase.modules.TrackRef
import com.example.ytmusicbase.playback.PlaybackService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Immutable
data class NowPlaying(
    val id: String,
    val title: String,
    val artist: String,
    val artworkUrl: String?,
    val sourceLabel: String = "",
    val quality: String? = null,
    val notice: String? = null,
)

@Immutable
data class QueueItem(
    val key: String,
    val title: String,
    val artist: String,
    val artworkUrl: String?,
)

/** Playback position, in its own flow so ticking only redraws the seek bar and progress line. */
@Immutable
data class Progress(val positionMs: Long = 0L, val durationMs: Long = 0L)

// The screen state is split by who reads it, so a change only redraws the parts that show it.

@Immutable
data class SearchState(
    val searching: Boolean = false,
    val hasSearched: Boolean = false,
    val searchError: String? = null,
    val results: List<Track> = emptyList(),
    val warnings: List<String> = emptyList(),
    val suggestions: List<String> = emptyList(),
    /** True while the user is editing the query (suggestions shown instead of results). */
    val editing: Boolean = false,
)

/** What the mini player and the full player show. */
@Immutable
data class PlayerState(
    val nowPlaying: NowPlaying? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val error: String? = null,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val hasNext: Boolean = false,
    val autoplay: Boolean = true,
    val queueSize: Int = 0,
)

@Immutable
data class QueueState(
    val items: List<QueueItem> = emptyList(),
    val index: Int = -1,
    val autoplay: Boolean = true,
    val loadingSimilar: Boolean = false,
    val similarError: String? = null,
)

/** Which song lists highlight. Changes far less often than [PlayerState]. */
@Immutable
data class Highlight(val key: String? = null, val playing: Boolean = false)

/** Rewrites a Google image URL ("...=w226-h226-...") to the requested square size. */
fun String.withImageSize(px: Int): String =
    replace(Regex("=w\\d+-h\\d+"), "=w$px-h$px")

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val container = getApplication<MusicApp>().container
    private val appPrefs = container.appPrefs
    private val library = container.library

    /** Compose state rather than a flow, so the text field never lags behind the keyboard. */
    var query by mutableStateOf("")
        private set

    private val _searchState = MutableStateFlow(SearchState())
    val searchState: StateFlow<SearchState> = _searchState.asStateFlow()

    private val _playerState = MutableStateFlow(PlayerState(autoplay = appPrefs.state.value.autoplay))
    val playerState: StateFlow<PlayerState> = _playerState.asStateFlow()

    private val _queueState = MutableStateFlow(QueueState(autoplay = appPrefs.state.value.autoplay))
    val queueState: StateFlow<QueueState> = _queueState.asStateFlow()

    val highlight: StateFlow<Highlight> = _playerState
        .map { Highlight(it.nowPlaying?.id, it.isPlaying) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, Highlight())

    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress.asStateFlow()

    private val autoplayOn: Boolean get() = appPrefs.state.value.autoplay

    private var controller: MediaController? = null
    private var pendingPlay: Pair<Track, List<Track>>? = null
    private var queueDurations: Map<String, Long> = emptyMap()
    private var searchJob: Job? = null
    private var radioJob: Job? = null
    private var suggestJob: Job? = null
    private var errorJob: Job? = null
    private var countedKey: String? = null

    private val controllerFuture = MediaController.Builder(
        application,
        SessionToken(application, ComponentName(application, PlaybackService::class.java)),
    ).buildAsync()

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refreshFromPlayer()

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            errorJob?.cancel()
            _playerState.update { it.copy(error = null) }
            countedKey = null
            topUpSimilar()
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) = refreshQueue()

        override fun onPlayerError(error: PlaybackException) = showErrorIfItPersists(error)
    }

    init {
        viewModelScope.launch {
            appPrefs.state.map { it.autoplay }.distinctUntilChanged().collect { on ->
                _playerState.update { it.copy(autoplay = on) }
                _queueState.update { it.copy(autoplay = on) }
                if (!on) {
                    radioJob?.cancel()
                    _queueState.update { it.copy(loadingSimilar = false) }
                }
            }
        }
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
                    _playerState.update { it.copy(error = "Player service unavailable: ${e.safeMessage()}") }
                }
            },
            ContextCompat.getMainExecutor(application),
        )

        // Re-publish now-playing when a fallback notice appears or clears.
        viewModelScope.launch {
            container.registry.notices.collect { refreshFromPlayer() }
        }

        // Position ticks only matter while audio is actually playing. They go to their own flow.
        viewModelScope.launch {
            while (isActive) {
                delay(400)
                val c = controller ?: continue
                if (c.isPlaying) {
                    publishProgress(c)
                    recordPlayIfDue(c)
                }
            }
        }
    }

    // ---- search ---------------------------------------------------------------------------

    fun onQueryChange(value: String) {
        query = value
        _searchState.update { it.copy(editing = true) }
        suggestJob?.cancel()
        val q = value.trim()
        if (q.isEmpty()) {
            _searchState.update { it.copy(suggestions = emptyList()) }
            return
        }
        suggestJob = viewModelScope.launch {
            delay(250) // debounce typing
            try {
                val list = container.registry.youtube.suggest(q)
                _searchState.update { it.copy(suggestions = list) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _searchState.update { it.copy(suggestions = emptyList()) }
            }
        }
    }

    fun setEditing(editing: Boolean) = _searchState.update { it.copy(editing = editing) }

    fun searchFor(text: String) {
        onQueryChange(text)
        search()
    }

    fun search() {
        val text = query.trim()
        if (text.isEmpty()) return
        searchJob?.cancel()
        suggestJob?.cancel()
        appPrefs.addRecentSearch(text)
        searchJob = viewModelScope.launch {
            _searchState.update { it.copy(searching = true, searchError = null, editing = false, suggestions = emptyList()) }
            try {
                val outcome = container.registry.search(text)
                _searchState.update {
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
                _searchState.update {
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

    fun clearQuery() {
        searchJob?.cancel()
        suggestJob?.cancel()
        query = ""
        _searchState.value = SearchState(editing = true)
    }

    // ---- playback -------------------------------------------------------------------------

    /** Plays [song] and queues the rest of [queue] (the current results) around it. */
    fun play(song: Track, queue: List<Track> = _searchState.value.results) {
        val c = controller
        if (c == null) {
            pendingPlay = song to queue
            return
        }
        val autoplay = autoplayOn
        // With autoplay on, the queue starts with just this song and similar ones are appended.
        val list = if (!autoplay && queue.any { it.key == song.key }) queue else listOf(song)
        queueDurations = list.associate { it.key to it.durationMs }
        radioJob?.cancel()
        val items = list.map(::toMediaItem)
        c.setMediaItems(items, list.indexOfFirst { it.key == song.key }, C.TIME_UNSET)
        _playerState.update { it.copy(error = null) }
        c.prepare()
        c.play()
        if (autoplay) loadSimilar(song.ref())
    }

    private fun loadSimilar(seed: TrackRef) {
        radioJob?.cancel()
        radioJob = viewModelScope.launch {
            _queueState.update { it.copy(loadingSimilar = true, similarError = null) }
            try {
                val similar = container.registry.similarTo(seed)
                val c = controller ?: return@launch
                val existing = (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId }.toSet()
                val fresh = similar.filter { it.key !in existing && it.key != seed.key }.take(25)
                if (fresh.isNotEmpty()) {
                    queueDurations = queueDurations + fresh.associate { it.key to it.durationMs }
                    c.addMediaItems(fresh.map(::toMediaItem))
                } else if (similar.isEmpty()) {
                    _queueState.update { it.copy(similarError = "No similar songs found") }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _queueState.update { it.copy(similarError = "Couldn't load similar songs - ${e.safeMessage()}") }
            } finally {
                if (radioJob === currentCoroutineContext()[Job]) {
                    _queueState.update { it.copy(loadingSimilar = false) }
                }
            }
        }
    }

    /** Keeps the queue from running dry: when 2 or fewer songs remain, fetch more like the last one. */
    private fun topUpSimilar() {
        val c = controller ?: return
        if (!autoplayOn || radioJob?.isActive == true || c.mediaItemCount == 0) return
        if (c.mediaItemCount - c.currentMediaItemIndex > 3) return
        val uri = c.getMediaItemAt(c.mediaItemCount - 1).localConfiguration?.uri ?: return
        loadSimilar(TrackRef.parse(uri) ?: return)
    }

    fun toggleAutoplay() {
        val on = !autoplayOn
        appPrefs.update { it.copy(autoplay = on) }
        _queueState.update { it.copy(similarError = null) }
        if (on) {
            val c = controller ?: return
            val uri = c.currentMediaItem?.localConfiguration?.uri ?: return
            loadSimilar(TrackRef.parse(uri) ?: return)
        }
    }

    /** Plays [tracks] exactly as given (playlists, albums, Replay): no results-list queue, no radio seed. */
    fun playList(tracks: List<Track>, startIndex: Int = 0, shuffle: Boolean = false) {
        val c = controller ?: return
        if (tracks.isEmpty()) return
        val list = if (shuffle) tracks.shuffled() else tracks
        val start = if (shuffle) 0 else startIndex.coerceIn(0, list.lastIndex)
        radioJob?.cancel()
        queueDurations = list.associate { it.key to it.durationMs }
        c.setMediaItems(list.map(::toMediaItem), start, C.TIME_UNSET)
        _playerState.update { it.copy(error = null) }
        _queueState.update { it.copy(similarError = null, loadingSimilar = false) }
        c.prepare()
        c.play()
    }

    /** The currently loaded track as a [Track], for "add to playlist" and similar actions. */
    fun currentTrack(): Track? {
        val c = controller ?: return null
        val item = c.currentMediaItem ?: return null
        return trackFromMediaItem(item)
    }

    private fun trackFromMediaItem(m: MediaItem): Track? {
        val ref = TrackRef.parse(m.localConfiguration?.uri ?: return null) ?: return null
        return Track(
            sourceId = ref.sourceId,
            sourceName = container.registry.byId(ref.sourceId)?.displayName.orEmpty(),
            id = ref.id,
            title = m.mediaMetadata.title?.toString().orEmpty(),
            artist = m.mediaMetadata.artist?.toString().orEmpty(),
            durationMs = ref.durationMs,
            artworkUrl = m.mediaMetadata.artworkUri?.toString(),
            mimeHint = m.localConfiguration?.mimeType,
            artistId = ref.artistId,
        )
    }

    /** Counts a play once a song has been heard for 30 s (or half of a short song). */
    private fun recordPlayIfDue(c: MediaController) {
        val item = c.currentMediaItem ?: return
        if (countedKey == item.mediaId) return
        val duration = c.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: queueDurations[item.mediaId] ?: 0L
        val threshold = if (duration > 0) minOf(30_000L, duration / 2).coerceAtLeast(5_000L) else 30_000L
        if (c.currentPosition >= threshold) {
            countedKey = item.mediaId
            trackFromMediaItem(item)?.let(library::recordPlay)
        }
    }

    private fun publishProgress(c: MediaController) {
        val playerDuration = c.duration.takeIf { it != C.TIME_UNSET && it > 0 }
        val fallback = c.currentMediaItem?.let { queueDurations[it.mediaId] } ?: 0L
        _progress.value = Progress(c.currentPosition.coerceAtLeast(0L), playerDuration ?: fallback)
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
        _queueState.update { it.copy(items = items, index = c.currentMediaItemIndex) }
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

    // ---- controls -------------------------------------------------------------------------

    fun togglePlayPause() {
        val c = controller ?: return
        if (c.isPlaying) {
            c.pause()
            return
        }
        _playerState.update { it.copy(error = null) }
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
        _progress.update { it.copy(positionMs = positionMs) }
    }

    // ---- state from the player ------------------------------------------------------------

    /** The player service retries or skips on its own, so only report what it couldn't get past. */
    private fun showErrorIfItPersists(error: PlaybackException) {
        val detail = (error.cause?.message ?: error.message).orEmpty().scrubUrls().take(160)
        val text = error.errorCodeName + if (detail.isNotEmpty()) ": $detail" else ""
        errorJob?.cancel()
        errorJob = viewModelScope.launch {
            delay(1_500)
            if (controller?.playerError != null) _playerState.update { it.copy(error = text) }
        }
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
        val recovered = c.playerError == null
        if (recovered) errorJob?.cancel()
        publishProgress(c)
        _playerState.update {
            it.copy(
                nowPlaying = now,
                isPlaying = c.isPlaying,
                isBuffering = c.playbackState == Player.STATE_BUFFERING,
                error = if (recovered) null else it.error,
                shuffle = c.shuffleModeEnabled,
                repeatMode = c.repeatMode,
                hasNext = c.hasNextMediaItem(),
                queueSize = c.mediaItemCount,
            )
        }
        _queueState.update { it.copy(index = c.currentMediaItemIndex) }
    }

    override fun onCleared() {
        searchJob?.cancel()
        suggestJob?.cancel()
        radioJob?.cancel()
        errorJob?.cancel()
        controller?.removeListener(playerListener)
        MediaController.releaseFuture(controllerFuture)
        controller = null
        super.onCleared()
    }
}
