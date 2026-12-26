package com.example.ytmusicbase.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import com.example.ytmusicbase.data.isConnectivityProblem
import com.example.ytmusicbase.data.safeMessage
import com.example.ytmusicbase.modules.ModuleRegistry
import com.example.ytmusicbase.modules.TrackRef
import java.io.IOException
import java.net.ConnectException
import kotlinx.coroutines.runBlocking

/**
 * Turns the placeholder `track://<source>/<id>` URI of a MediaItem into a real location right
 * before ExoPlayer opens it, on ExoPlayer's loader thread. The registry picks the module and
 * falls back to YouTube Music when that module fails.
 *
 * Resolving lazily means a paused track whose URL expired is simply re-resolved on the next
 * open or seek. Resolved URLs (which may carry tokens) exist only inside the returned
 * [DataSpec]; nothing here logs them.
 */
@OptIn(UnstableApi::class)
internal class StreamResolver(
    private val registry: ModuleRegistry,
) : ResolvingDataSource.Resolver {

    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val ref = TrackRef.parse(dataSpec.uri) ?: throw IOException("Unsupported media item")

        val stream = try {
            runBlocking { registry.resolveWithFallback(ref) }
        } catch (e: IOException) {
            throw e
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            // The cause is left out because its message may hold a URL; only its kind is kept.
            if (e.isConnectivityProblem()) throw ConnectException(e.safeMessage())
            throw IOException(e.safeMessage())
        }

        val target = Uri.parse(stream.url)
        if (target.scheme?.lowercase() !in ALLOWED_SCHEMES) {
            throw IOException("Resolved stream location was rejected")
        }

        val rangeInfo = stream.rangeChunkBytes?.let {
            BoundedRangeInfo(
                totalLength = stream.totalLength ?: C.LENGTH_UNSET.toLong(),
                chunkSize = it,
            )
        }

        return dataSpec.buildUpon()
            .setUri(target)
            .setHttpRequestHeaders(dataSpec.httpRequestHeaders + stream.headers)
            .setCustomData(rangeInfo)
            .build()
    }

    /** Keeps resolved URLs out of ExoPlayer's load events and any listener that might log them. */
    override fun resolveReportedUri(uri: Uri): Uri = REPORTED_URI

    private companion object {
        val ALLOWED_SCHEMES = setOf("https", "http", "content")
        val REPORTED_URI: Uri = Uri.parse("track://resolved/item")
    }
}
