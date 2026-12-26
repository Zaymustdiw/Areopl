package com.example.ytmusicbase.data

import io.ktor.client.plugins.HttpRequestTimeoutException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** A track that stays unplayable however often it is asked for, so the player doesn't keep retrying. */
class StreamUnavailableException(
    message: String = "No playable audio stream was returned for this track",
) : IOException(message)

/** True when the connection failed rather than the song, so the song is worth keeping. */
fun Throwable.isConnectivityProblem(): Boolean =
    generateSequence(this) { it.cause }.any {
        it is UnknownHostException || it is SocketException || it is SocketTimeoutException ||
            it is HttpRequestTimeoutException
    }

private val URL_REGEX = Regex("""https?://\S+""")

/**
 * A short description that is safe to show in the UI. Any URL is replaced, so a signed media
 * URL can never end up on screen even if a lower layer put one in an exception message.
 */
fun Throwable.safeMessage(): String {
    val type = this::class.simpleName ?: "Error"
    val detail = (message ?: "")
        .replace(URL_REGEX, "<url>")
        .replace('\n', ' ')
        .trim()
        .take(160)
    return if (detail.isEmpty()) type else "$type: $detail"
}

fun String.scrubUrls(): String = replace(URL_REGEX, "<url>")
