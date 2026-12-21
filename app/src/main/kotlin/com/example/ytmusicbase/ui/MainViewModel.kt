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
import com.metrolist.innertubex.pages.SongItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class UiState(
    val query: String = "",
    val searching: Boolean = false,
    val hasSearched: Boolean = false,
    val searchError: String? = null,
    val results: List<SongItem> = emptyList(),

    val current: SongItem? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val playbackError: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val container = getApplication<MusicApp>().container

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var controller: MediaController? = null
    private var pendingSong: SongItem? = null
    private var searchJob: Job? = null

    private val controllerFuture = MediaController.Builder(
        application,
        SessionToken(application, ComponentName(application, PlaybackService::class.java)),
    ).buildAsync()

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refreshFromPlayer()

        override fun onPlayerError(error: PlaybackException) {
            val detail = (error.cause?.message ?: error.message).orEmpty().scrubUrls().take(160)
            _state.update {
                it.copy(playbackError = "${error.errorCodeName}${if (detail.isNotEmpty()) ": $detail" else ""}")
            }
        }
    }

    init {
        controllerFuture.addListener(
            {
                try {
                    val connected = controllerFuture.get()
                    controller = connected
                    connected.addListener(playerListener)
                    pendingSong?.also { pendingSong = null; play(it) } ?: refreshFromPlayer()
                } catch (e: Exception) {
                    _state.update { it.copy(playbackError = "Player service unavailable: ${e.safeMessage()}") }
                }
            },
            ContextCompat.getMainExecutor(application),
        )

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

    fun search() {
        val query = _state.value.query.trim()
        if (query.isEmpty()) return
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _state.update { it.copy(searching = true, searchError = null) }
            try {
                val songs = container.searchSongs(query)
                _state.update { it.copy(results = songs, searching = false, hasSearched = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        results = emptyList(),
                        searching = false,
                        hasSearched = true,
                        searchError = "Search failed - ${e.safeMessage()}",
                    )
                }
            }
        }
    }

    fun play(song: SongItem) {
        val c = controller
        if (c == null) {
            pendingSong = song
            return
        }
        val artist = song.artists.joinToString(", ") { it.name }
        val item = MediaItem.Builder()
            .setMediaId(song.id)
            // Placeholder: PlaybackService's resolver swaps in the real stream URL when it loads.
            .setUri("https://music.youtube.com/watch?v=${song.id}")
            .setCustomCacheKey(song.id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(artist)
                    .setArtworkUri(song.thumbnail?.let(Uri::parse))
                    .build(),
            )
            .build()
        _state.update {
            it.copy(
                current = song,
                playbackError = null,
                positionMs = 0L,
                durationMs = (song.durationSeconds ?: 0) * 1000L,
            )
        }
        c.setMediaItem(item)
        c.prepare()
        c.play()
    }

    fun togglePlayPause() {
        val c = controller ?: return
        if (c.isPlaying) {
            c.pause()
            return
        }
        _state.update { it.copy(playbackError = null) }
        when (c.playbackState) {
            Player.STATE_ENDED -> c.seekTo(0)
            Player.STATE_IDLE -> c.prepare() // e.g. after an error; re-runs stream extraction
        }
        c.play()
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs)
        _state.update { it.copy(positionMs = positionMs) }
    }

    private fun refreshFromPlayer() {
        val c = controller ?: return
        val playerDuration = c.duration.takeIf { it != C.TIME_UNSET && it > 0 }
        _state.update {
            it.copy(
                isPlaying = c.isPlaying,
                isBuffering = c.playbackState == Player.STATE_BUFFERING,
                positionMs = c.currentPosition.coerceAtLeast(0L),
                durationMs = playerDuration ?: it.durationMs,
            )
        }
    }

    override fun onCleared() {
        searchJob?.cancel()
        controller?.removeListener(playerListener)
        MediaController.releaseFuture(controllerFuture)
        controller = null
        super.onCleared()
    }
}
