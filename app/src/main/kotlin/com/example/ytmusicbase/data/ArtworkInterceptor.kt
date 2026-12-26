package com.example.ytmusicbase.data

import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.size.Dimension

/**
 * Makes cover art cheaper to load.
 *
 * Google artwork URLs carry their size ("=w544-h544"), so lists ask for the size they actually
 * show, which is several times smaller to download and decode. Subsonic signs every URL with a
 * fresh salt, so its covers are cached without the signature instead of being fetched again.
 */
class ArtworkInterceptor : Interceptor {

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        val url = request.data as? String ?: return chain.proceed()

        if (url.contains(SUBSONIC_COVER)) {
            val key = url.replace(SIGNATURE, "")
            val keyed = request.newBuilder().memoryCacheKey(key).diskCacheKey(key).build()
            return chain.withRequest(keyed).proceed()
        }

        val match = GOOGLE_SIZE.find(url) ?: return chain.proceed()
        val width = (chain.size.width as? Dimension.Pixels)?.px ?: return chain.proceed()
        val height = (chain.size.height as? Dimension.Pixels)?.px ?: return chain.proceed()
        val bucket = BUCKETS.firstOrNull { it >= maxOf(width, height) } ?: return chain.proceed()
        if (bucket >= match.groupValues[1].toInt()) return chain.proceed()

        val smaller = url.replaceRange(match.range, "=w$bucket-h$bucket")
        return chain.withRequest(request.newBuilder().data(smaller).build()).proceed()
    }

    private companion object {
        const val SUBSONIC_COVER = "/rest/getCoverArt.view"
        val SIGNATURE = Regex("&[ts]=[^&]*")
        val GOOGLE_SIZE = Regex("=w(\\d+)-h\\d+")
        val BUCKETS = intArrayOf(160, 320, 544)
    }
}
