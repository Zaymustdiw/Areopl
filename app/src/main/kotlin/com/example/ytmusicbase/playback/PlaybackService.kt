package com.example.ytmusicbase.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.example.ytmusicbase.MainActivity
import com.example.ytmusicbase.MusicApp

/**
 * Owns the ExoPlayer and its MediaSession. Media3 turns this into a foreground service with a
 * media notification while something is playing.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val registry = (application as MusicApp).container.registry

        // No user agent is set here on purpose: the headers a module returns (YouTube's include
        // its User-Agent) are applied per request by StreamResolver.
        // DefaultHttpDataSource sends "Accept-Encoding: identity" and a Range header for every
        // non-zero position, which is what clean byte-range seeking against Subsonic needs.
        val http = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
            .setAllowCrossProtocolRedirects(true)
        // DefaultDataSource adds content:// (local files) on top of http(s).
        val upstream = DefaultDataSource.Factory(this, http)

        val dataSourceFactory = ResolvingDataSource.Factory(
            DataSource.Factory { ChunkedRangeDataSource(upstream) },
            StreamResolver(registry),
        )

        // The placeholder URI has no file extension, so extractors are chosen from the response
        // Content-Type (audio/flac and audio/x-flac both map to the FLAC extractor) and then by
        // sniffing the header bytes. Constant-bitrate seeking makes MP3 seekable by byte offset.
        val extractors = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory, extractors))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        // A failed track usually means an expired or rejected URL: forget it so that pressing
        // play again re-runs extraction instead of reusing the same stream.
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                player.currentMediaItem?.mediaId?.let(registry::invalidate)
            }
        })

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    // Swiping the app away keeps music playing; if nothing is playing there is no reason to stay alive.
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
