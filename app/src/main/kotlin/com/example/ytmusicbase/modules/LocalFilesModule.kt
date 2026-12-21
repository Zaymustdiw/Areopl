package com.example.ytmusicbase.modules

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Audio files indexed by Android's MediaStore (FLAC, MP3, M4A, ...), played via content:// URIs. */
class LocalFilesModule(
    private val context: Context,
    private val settings: ModuleSettings,
) : AudioSourceModule {

    override val id = ID
    override val displayName = NAME
    override val isEnabled: Boolean get() = settings.state.value.localEnabled

    override suspend fun searchTracks(query: String): List<Track> = withContext(Dispatchers.IO) {
        requirePermission()
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.MIME_TYPE,
        )
        val selection = StringBuilder("${MediaStore.Audio.Media.IS_MUSIC} != 0")
        val args = ArrayList<String>()
        val q = query.trim().replace("%", "").replace("_", "")
        if (q.isNotEmpty()) {
            selection.append(
                " AND (${MediaStore.Audio.Media.TITLE} LIKE ? OR ${MediaStore.Audio.Media.ARTIST} LIKE ?" +
                    " OR ${MediaStore.Audio.Media.ALBUM} LIKE ? OR ${MediaStore.Audio.Media.DISPLAY_NAME} LIKE ?)",
            )
            repeat(4) { args += "%$q%" }
        }

        val out = ArrayList<Track>()
        context.contentResolver.query(
            COLLECTION,
            projection,
            selection.toString(),
            args.toTypedArray(),
            "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC",
        )?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val iTitle = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val iArtist = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val iDuration = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val iName = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val iMime = c.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
            while (c.moveToNext() && out.size < MAX_RESULTS) {
                val name = c.getString(iName).orEmpty()
                val ext = name.substringAfterLast('.', "")
                val artist = c.getString(iArtist).orEmpty().takeUnless { it == "<unknown>" }.orEmpty()
                out += Track(
                    sourceId = ID,
                    sourceName = NAME,
                    id = c.getLong(iId).toString(),
                    title = c.getString(iTitle).orEmpty().ifBlank { name.substringBeforeLast('.') },
                    artist = artist,
                    durationMs = c.getLong(iDuration),
                    artworkUrl = null,
                    formatHint = ext.takeIf { it.isNotEmpty() }?.uppercase(),
                    mimeHint = normalizeAudioMime(c.getString(iMime)) ?: mimeForSuffix(ext),
                )
            }
        }
        out
    }

    override suspend fun resolveStream(trackId: String): ResolvedStream = withContext(Dispatchers.IO) {
        requirePermission()
        val uri = uriFor(trackId)
        val opened = try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        } catch (e: Exception) {
            false
        }
        if (!opened) throw IOException("File not found or not readable (was it deleted?)")
        ResolvedStream(url = uri.toString())
    }

    override suspend fun testConnection(): ModuleHealthResult = runHealthCheck(
        search = { searchTracks("") },
        stream = { track ->
            val uri = uriFor(track.id)
            val buf = ByteArray(16)
            val n = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { it.read(buf) }
                    ?: throw IOException("Could not open file")
            }
            "Opened, format ${sniffFormat(buf, n.coerceAtLeast(0))}"
        },
    )

    private fun uriFor(trackId: String): Uri {
        val id = trackId.toLongOrNull() ?: throw IOException("Bad local track id")
        return ContentUris.withAppendedId(COLLECTION, id)
    }

    private fun requirePermission() {
        if (!hasPermission(context)) {
            throw IOException("Audio permission not granted - allow it in Settings > Modules")
        }
    }

    companion object {
        const val ID = "local"
        const val NAME = "Local files"
        private const val MAX_RESULTS = 50
        private val COLLECTION: Uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

        val requiredPermission: String
            get() = if (Build.VERSION.SDK_INT >= 33) {
                Manifest.permission.READ_MEDIA_AUDIO
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }

        fun hasPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, requiredPermission) == PackageManager.PERMISSION_GRANTED
    }
}
