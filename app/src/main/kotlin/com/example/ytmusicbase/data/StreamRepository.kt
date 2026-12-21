package com.example.ytmusicbase.data

import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.ExtractedStream
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Resolves a video ID into a playable [ExtractedStream] through InnerTubeX and caches it until it
 * is close to expiring.
 *
 * ExoPlayer re-opens the data source on every seek, so without this cache each seek would run a
 * full extraction. Nothing in here logs or prints a stream: signed URLs, headers and PO tokens
 * stay in memory only.
 */
class StreamRepository(private val extractor: InnerTubeExtractor) {

    private class Entry(val stream: ExtractedStream, val validUntilMs: Long)

    private val cache = LinkedHashMap<String, Entry>()
    private val extractMutex = Mutex()

    suspend fun get(videoId: String): ExtractedStream {
        cached(videoId)?.let { return it }
        return extractMutex.withLock {
            cached(videoId)?.let { return@withLock it }
            val stream = extractor.extract(
                videoId = videoId,
                hints = HINTS,
                audioQuality = AudioQuality.HIGH,
            ) ?: throw StreamUnavailableException()
            val now = System.currentTimeMillis()
            synchronized(cache) {
                cache[videoId] = Entry(stream, validUntil(stream, now))
                while (cache.size > MAX_ENTRIES) cache.remove(cache.keys.first())
            }
            stream
        }
    }

    /** Drops a cached stream, e.g. after a playback error such as an expired URL (HTTP 403). */
    fun invalidate(videoId: String) {
        synchronized(cache) { cache.remove(videoId) }
    }

    private fun cached(videoId: String): ExtractedStream? =
        synchronized(cache) {
            cache[videoId]?.takeIf { it.validUntilMs > System.currentTimeMillis() }?.stream
        }

    private fun validUntil(stream: ExtractedStream, now: Long): Long {
        val expiry = stream.expiresAt?.toEpochMilliseconds() ?: return now + DEFAULT_TTL_MS
        return minOf(expiry - EXPIRY_MARGIN_MS, now + MAX_TTL_MS)
    }

    private companion object {
        const val MAX_ENTRIES = 4
        const val DEFAULT_TTL_MS = 10 * 60 * 1000L
        const val MAX_TTL_MS = 60 * 60 * 1000L
        const val EXPIRY_MARGIN_MS = 60 * 1000L

        /**
         * Audio only, and only transports that plain Media3 progressive playback can consume:
         * direct URLs, optionally read in bounded Range chunks. HLS and SABR are switched off
         * because they need a different MediaSource / a custom DataSource.
         */
        val HINTS: ContentHints = ContentHints(wantVideo = false).withStreamCapabilities(
            allowHls = false,
            allowSabr = false,
            allowBoundedRange = true,
            allowProgressive = false,
        )
    }
}
