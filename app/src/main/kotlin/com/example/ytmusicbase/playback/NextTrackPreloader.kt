package com.example.ytmusicbase.playback

import androidx.media3.common.C
import androidx.media3.common.Player
import com.example.ytmusicbase.modules.ModuleRegistry
import com.example.ytmusicbase.modules.TrackRef
import com.example.ytmusicbase.modules.YouTubeModule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Extracts the next song's stream shortly after the current one starts, so pressing Next doesn't
 * have to wait for it. Only YouTube Music needs this; the other sources resolve immediately.
 */
internal class NextTrackPreloader(
    private val player: Player,
    private val registry: ModuleRegistry,
    private val scope: CoroutineScope,
) : Player.Listener {

    private var waiting: Job? = null
    private var pendingKey: String? = null

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(
                Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_TIMELINE_CHANGED,
                Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                Player.EVENT_REPEAT_MODE_CHANGED,
            )
        ) {
            schedule()
        }
    }

    private fun schedule() {
        val index = player.nextMediaItemIndex
        val uri = if (index == C.INDEX_UNSET) null else player.getMediaItemAt(index).localConfiguration?.uri
        val ref = uri?.let { TrackRef.parse(it) }?.takeIf { it.sourceId == YouTubeModule.ID }
        if (ref?.key == pendingKey) return
        pendingKey = ref?.key

        // Only the wait is cancelled. An extraction already under way is left to finish: if the
        // user has just pressed Next, that is the song now being opened.
        waiting?.cancel()
        if (ref == null) return
        waiting = scope.launch {
            delay(SETTLE_MS) // skipping quickly through songs shouldn't extract every one of them
            scope.launch(Dispatchers.Default) {
                try {
                    registry.resolveWithFallback(ref)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Playback extracts it again when it gets there, with its own error handling.
                }
            }
        }
    }

    private companion object {
        const val SETTLE_MS = 1_500L
    }
}
