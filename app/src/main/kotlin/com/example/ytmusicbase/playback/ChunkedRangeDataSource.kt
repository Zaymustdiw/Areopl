package com.example.ytmusicbase.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * Attached to a [DataSpec] (as `customData`) by [StreamResolver] when InnerTubeX says the stream
 * must be fetched in bounded Range chunks (`requireBoundedRange` / `useRangeChunks`).
 *
 * @param totalLength size of the whole resource, or [C.LENGTH_UNSET] if unknown.
 * @param chunkSize bytes requested per HTTP request.
 */
internal class BoundedRangeInfo(val totalLength: Long, val chunkSize: Long)

/**
 * Reads a resource through a sequence of bounded `Range: bytes=a-b` requests, which is how
 * InnerTubeX's own harness reads bounded-range streams. When the [DataSpec] carries no
 * [BoundedRangeInfo] it is a plain pass-through to the upstream source.
 */
@OptIn(UnstableApi::class)
internal class ChunkedRangeDataSource(
    private val upstreamFactory: DataSource.Factory,
) : DataSource {

    private val listeners = ArrayList<TransferListener>()
    private var upstream: DataSource? = null
    private var baseSpec: DataSpec? = null
    private var info: BoundedRangeInfo? = null

    private var passthrough = false
    private var finished = false
    private var position = 0L
    private var endExclusive = UNSET
    private var chunkRequested = 0L
    private var chunkRead = 0L

    override fun addTransferListener(transferListener: TransferListener) {
        if (!listeners.contains(transferListener)) listeners.add(transferListener)
        upstream?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val source = upstreamFactory.createDataSource()
        listeners.forEach { source.addTransferListener(it) }
        upstream = source

        val rangeInfo = dataSpec.customData as? BoundedRangeInfo
        if (rangeInfo == null) {
            passthrough = true
            return source.open(dataSpec)
        }

        passthrough = false
        finished = false
        baseSpec = dataSpec
        info = rangeInfo
        position = dataSpec.position
        endExclusive = when {
            dataSpec.length != UNSET -> position + dataSpec.length
            rangeInfo.totalLength != UNSET -> rangeInfo.totalLength
            else -> UNSET
        }
        if (endExclusive != UNSET && position >= endExclusive) {
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        try {
            openNextChunk()
        } catch (e: Exception) {
            close()
            throw e
        }
        return if (endExclusive != UNSET) endExclusive - position else UNSET
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val source = upstream ?: return C.RESULT_END_OF_INPUT
        if (passthrough) return source.read(buffer, offset, length)
        if (length == 0) return 0

        while (true) {
            if (finished) return C.RESULT_END_OF_INPUT
            val read = source.read(buffer, offset, length)
            if (read != C.RESULT_END_OF_INPUT) {
                position += read
                chunkRead += read
                return read
            }
            // This chunk is exhausted.
            source.close()
            val resourceEnded = chunkRead < chunkRequested ||
                (endExclusive != UNSET && position >= endExclusive)
            if (resourceEnded) {
                finished = true
                return C.RESULT_END_OF_INPUT
            }
            openNextChunk()
        }
    }

    override fun getUri(): Uri? = upstream?.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        upstream?.responseHeaders ?: emptyMap()

    override fun close() {
        try {
            upstream?.close()
        } finally {
            upstream = null
            baseSpec = null
            info = null
            passthrough = false
            finished = false
        }
    }

    private fun openNextChunk() {
        val source = checkNotNull(upstream)
        val base = checkNotNull(baseSpec)
        val rangeInfo = checkNotNull(info)

        var length = rangeInfo.chunkSize
        if (endExclusive != UNSET) length = minOf(length, endExclusive - position)
        chunkRequested = length
        chunkRead = 0
        source.open(base.subrange(position - base.position, length))
    }

    private companion object {
        val UNSET = C.LENGTH_UNSET.toLong()
    }
}
