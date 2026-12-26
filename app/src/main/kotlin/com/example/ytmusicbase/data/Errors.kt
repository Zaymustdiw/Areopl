package com.example.ytmusicbase.data

import java.io.IOException

/** A track that stays unplayable however often it is asked for, so the player doesn't keep retrying. */
class StreamUnavailableException(
    message: String = "No playable audio stream was returned for this track",
) : IOException(message)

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
