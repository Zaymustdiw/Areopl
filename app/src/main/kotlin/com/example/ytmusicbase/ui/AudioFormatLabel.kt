package com.example.ytmusicbase.ui

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi

/** Describes what ExoPlayer actually selected, e.g. "FLAC - 44.1 kHz - 912 kbps". Null until known. */
@OptIn(UnstableApi::class)
internal fun audioFormatLabel(tracks: Tracks): String? {
    val group = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected } ?: return null
    val index = (0 until group.length).firstOrNull { group.isTrackSelected(it) } ?: return null
    val f = group.getTrackFormat(index)

    val codec = when (f.sampleMimeType) {
        MimeTypes.AUDIO_FLAC -> "FLAC"
        MimeTypes.AUDIO_MPEG -> "MP3"
        MimeTypes.AUDIO_AAC -> "AAC"
        MimeTypes.AUDIO_OPUS -> "Opus"
        MimeTypes.AUDIO_VORBIS -> "Vorbis"
        MimeTypes.AUDIO_ALAC -> "ALAC"
        MimeTypes.AUDIO_RAW -> "PCM"
        null -> return null
        else -> f.sampleMimeType!!.substringAfter('/').uppercase()
    }
    val parts = ArrayList<String>()
    parts += codec
    if (f.sampleRate != Format.NO_VALUE && f.sampleRate > 0) {
        val rate = f.sampleRate
        parts += if (rate % 1000 == 0) "${rate / 1000} kHz" else "%.1f kHz".format(rate / 1000.0)
    }
    if (f.bitrate != Format.NO_VALUE && f.bitrate > 0) parts += "${f.bitrate / 1000} kbps"
    return parts.joinToString(" - ")
}
