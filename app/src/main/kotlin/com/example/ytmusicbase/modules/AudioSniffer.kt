package com.example.ytmusicbase.modules

private fun ByteArray.matches(offset: Int, text: String, len: Int): Boolean =
    len >= offset + text.length && text.indices.all { this[offset + it] == text[it].code.toByte() }

/** Identifies the container from the first bytes of a file/stream. */
internal fun sniffFormat(b: ByteArray, len: Int = b.size): String = when {
    b.matches(0, "fLaC", len) -> "FLAC"
    b.matches(0, "ID3", len) -> "MP3"
    len >= 2 && (b[0].toInt() and 0xFF) == 0xFF && (b[1].toInt() and 0xE0) == 0xE0 -> "MP3"
    b.matches(0, "OggS", len) -> "Ogg"
    b.matches(0, "RIFF", len) -> "WAV"
    b.matches(4, "ftyp", len) -> "MP4/M4A"
    else -> "unknown"
}

/** Maps a file suffix to the MIME type ExoPlayer's extractors recognise. */
internal fun mimeForSuffix(suffix: String?): String? = when (suffix?.lowercase()) {
    "flac" -> "audio/flac"
    "mp3" -> "audio/mpeg"
    "ogg", "oga" -> "audio/ogg"
    "opus" -> "audio/opus"
    "m4a", "mp4" -> "audio/mp4"
    "aac" -> "audio/aac"
    "wav" -> "audio/wav"
    else -> null
}

internal fun normalizeAudioMime(mime: String?): String? = when (mime?.lowercase()) {
    null, "" -> null
    "audio/x-flac" -> "audio/flac"
    "audio/x-wav", "audio/wave" -> "audio/wav"
    else -> mime
}
