package com.example.ytmusicbase.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import com.example.ytmusicbase.data.StreamRepository
import com.example.ytmusicbase.data.safeMessage
import java.io.IOException
import java.net.URI
import kotlinx.coroutines.runBlocking

/**
 * Turns the placeholder `https://music.youtube.com/watch?v=<id>` URI of a MediaItem into the real,
 * signed audio URL right before ExoPlayer opens it, on ExoPlayer's loader thread.
 *
 * Resolving lazily (instead of when the item is queued) means a paused track whose URL has
 * expired is simply re-extracted the next time it is opened or seeked.
 *
 * The signed URL, the headers and the PO-token-bearing parameters exist only inside the returned
 * [DataSpec]; nothing here logs them.
 */
@OptIn(UnstableApi::class)
internal class StreamResolver(
    private val streams: StreamRepository,
) : ResolvingDataSource.Resolver {

    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val videoId = dataSpec.key
            ?: dataSpec.uri.getQueryParameter("v")
            ?: throw IOException("Missing track id")

        val stream = try {
            // Runs on the loader thread; an interrupt (skip / release) cancels the coroutine.
            runBlocking { streams.get(videoId) }
        } catch (e: IOException) {
            throw e
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            throw IOException(e.safeMessage())
        }

        if (!isAllowedMediaUrl(stream.audioUrl)) {
            throw IOException("Resolved stream URL was rejected")
        }

        // The harness never forwards Range / Accept-Encoding from the stream; the data source sets them.
        val headers = stream.headers.filterKeys {
            !it.equals("Range", ignoreCase = true) && !it.equals("Accept-Encoding", ignoreCase = true)
        }

        val rangeInfo = if (stream.requireBoundedRange || stream.useRangeChunks) {
            BoundedRangeInfo(
                totalLength = stream.contentLengthBytes?.takeIf { it > 0 } ?: C.LENGTH_UNSET.toLong(),
                chunkSize = stream.rangeChunkSizeBytes
                    .takeIf { it > 0 }
                    ?.coerceIn(MIN_CHUNK_BYTES, MAX_CHUNK_BYTES)
                    ?: DEFAULT_CHUNK_BYTES,
            )
        } else {
            null
        }

        return dataSpec.buildUpon()
            .setUri(Uri.parse(stream.audioUrl))
            .setHttpRequestHeaders(dataSpec.httpRequestHeaders + headers)
            .setCustomData(rangeInfo)
            .build()
    }

    /** Keeps the signed URL out of ExoPlayer's load events and any listener that might log them. */
    override fun resolveReportedUri(uri: Uri): Uri = REPORTED_URI

    private companion object {
        const val MIN_CHUNK_BYTES = 64L * 1024
        const val MAX_CHUNK_BYTES = 1024L * 1024
        const val DEFAULT_CHUNK_BYTES = 512L * 1024
        val REPORTED_URI: Uri = Uri.parse("https://music.youtube.com/watch")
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
