package com.example.ytmusicbase.playback

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.example.ytmusicbase.modules.LocalFilesModule
import com.example.ytmusicbase.modules.ModuleRegistry
import io.ktor.client.plugins.HttpRequestTimeoutException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.math.abs

/**
 * Gets past playback errors without the user having to: a failed song is tried once more with a
 * freshly extracted stream (the usual cause is an expired URL) and then skipped. While the device
 * is offline nothing is retried or skipped; pressing Play tries again.
 */
internal class PlaybackRecovery(
    private val player: Player,
    private val registry: ModuleRegistry,
    private val isOnline: () -> Boolean,
    private val onSkipped: (title: String) -> Unit,
) : Player.Listener {

    private var retriedKey: String? = null
    private var retriedAtMs = 0L
    private var skippedInARow = 0

    override fun onPlayerError(error: PlaybackException) {
        val item = player.currentMediaItem ?: return
        val key = item.mediaId
        // Forget the stream, so the retry (or pressing Play) extracts a new one.
        registry.invalidate(key)

        val needsNetwork = !key.startsWith("${LocalFilesModule.ID}:")
        if (needsNetwork && (!isOnline() || error.isConnectivityProblem())) return

        val position = player.currentPosition
        val alreadyRetried = retriedKey == key && abs(position - retriedAtMs) < PROGRESS_MS
        if (!alreadyRetried) {
            retriedKey = key
            retriedAtMs = position
            player.prepare()
        } else if (skippedInARow < MAX_SKIPS && player.hasNextMediaItem()) {
            skippedInARow++
            onSkipped(item.mediaMetadata.title?.toString().orEmpty())
            player.seekToNextMediaItem()
            player.prepare()
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_READY) skippedInARow = 0
    }

    private fun PlaybackException.isConnectivityProblem(): Boolean =
        errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            generateSequence<Throwable>(cause) { it.cause }.any {
                it is UnknownHostException || it is ConnectException ||
                    it is SocketTimeoutException || it is HttpRequestTimeoutException
            }

    private companion object {
        const val MAX_SKIPS = 3
        const val PROGRESS_MS = 10_000L
    }
}
