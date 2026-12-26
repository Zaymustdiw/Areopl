package com.example.ytmusicbase.modules

import android.net.Uri
import com.example.ytmusicbase.data.safeMessage
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

/**
 * Subsonic / Navidrome (OpenSubsonic API 1.16.1). Streams the original file (`format=raw`), so FLAC
 * stays FLAC, and relies on the server's HTTP Range support for seeking.
 *
 * Request URLs contain the salted token; they are never logged, and error text is URL-scrubbed.
 */
class SubsonicModule(
    private val httpClient: HttpClient,
    private val settings: ModuleSettings,
) : AudioSourceModule {

    override val id = ID
    override val displayName = NAME
    override val isEnabled: Boolean get() = settings.state.value.subsonicEnabled

    private class Config(val baseUrl: String, val user: String, val password: String)

    private class Probe(val code: Int, val contentType: String, val rangeOk: Boolean, val format: String)

    private val probeCache = ConcurrentHashMap<String, Long>()

    override suspend fun searchTracks(query: String): List<Track> = withContext(Dispatchers.Default) {
        val c = requireConfig()
        val root = call(
            c, "search3",
            mapOf("query" to query, "songCount" to "40", "artistCount" to "0", "albumCount" to "0"),
        )
        val songs = root.optJSONObject("searchResult3")?.optJSONArray("song") ?: return@withContext emptyList<Track>()
        val out = ArrayList<Track>()
        for (i in 0 until songs.length()) {
            val s = songs.optJSONObject(i) ?: continue
            val songId = s.optString("id")
            if (songId.isEmpty()) continue
            val suffix = s.optString("suffix").takeIf { it.isNotEmpty() }
            val cover = s.optString("coverArt").takeIf { it.isNotEmpty() }
            out += Track(
                sourceId = ID,
                sourceName = NAME,
                id = songId,
                title = s.optString("title").ifBlank { "Unknown title" },
                artist = s.optString("artist"),
                durationMs = s.optLong("duration", 0L) * 1000L,
                artworkUrl = cover?.let { endpoint(c, "getCoverArt", mapOf("id" to it, "size" to "544")) },
                formatHint = suffix?.uppercase(),
                mimeHint = mimeForSuffix(suffix),
            )
        }
        out
    }

    override suspend fun resolveStream(trackId: String): ResolvedStream {
        val c = requireConfig()
        val url = endpoint(c, "stream", mapOf("id" to trackId, "format" to "raw"))
        val cacheKey = "${c.baseUrl}|${c.user}|$trackId"
        val now = System.currentTimeMillis()
        if ((probeCache[cacheKey] ?: 0L) < now) {
            probe(url) // throws if the server answers with an error instead of audio
            probeCache[cacheKey] = now + PROBE_TTL_MS
        }
        return ResolvedStream(url = url)
    }

    override fun invalidate(trackId: String) {
        probeCache.keys.removeAll { it.endsWith("|$trackId") }
    }

    override suspend fun testConnection(): ModuleHealthResult = runHealthCheck(
        search = {
            var found = searchTracks("")
            if (found.isEmpty()) found = searchTracks("a")
            found
        },
        stream = { track ->
            val c = requireConfig()
            val p = probe(endpoint(c, "stream", mapOf("id" to track.id, "format" to "raw")))
            "HTTP ${p.code} - ${p.contentType.ifBlank { "no content-type" }} - " +
                "${if (p.rangeOk) "range seeking OK" else "no range support"} - ${p.format}"
        },
    )

    // ---- plumbing ------------------------------------------------------------------------

    private fun requireConfig(): Config {
        val s = settings.state.value
        val base = normalizeBaseUrl(s.subsonicUrl) ?: throw IOException("Server URL is empty or invalid")
        if (s.subsonicUser.isBlank()) throw IOException("Username is empty")
        return Config(base, s.subsonicUser.trim(), s.subsonicPassword)
    }

    private fun endpoint(c: Config, name: String, params: Map<String, String>): String {
        val salt = ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val token = MessageDigest.getInstance("MD5")
            .digest((c.password + salt).toByteArray())
            .joinToString("") { "%02x".format(it) }
        val b = Uri.parse(c.baseUrl).buildUpon()
            .appendEncodedPath("rest/$name.view")
            .appendQueryParameter("u", c.user)
            .appendQueryParameter("t", token)
            .appendQueryParameter("s", salt)
            .appendQueryParameter("v", API_VERSION)
            .appendQueryParameter("c", CLIENT)
            .appendQueryParameter("f", "json")
        params.forEach { (k, v) -> b.appendQueryParameter(k, v) }
        return b.build().toString()
    }

    private suspend fun call(c: Config, name: String, params: Map<String, String>): JSONObject {
        val body = try {
            val resp = httpClient.get(endpoint(c, name, params))
            if (!resp.status.isSuccess()) throw IOException("HTTP ${resp.status.value}")
            resp.bodyAsText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IOException(e.safeMessage())
        }
        val root = try {
            JSONObject(body).getJSONObject("subsonic-response")
        } catch (e: JSONException) {
            throw IOException("Not a Subsonic server (unexpected response)")
        }
        if (root.optString("status") != "ok") {
            val err = root.optJSONObject("error")
            val msg = err?.optString("message").orEmpty()
            throw IOException("Server error ${err?.optInt("code") ?: "?"}: $msg".take(160))
        }
        return root
    }

    /** GET bytes 0-15 and make sure it is audio, not a Subsonic error document. */
    private suspend fun probe(url: String): Probe = withContext(Dispatchers.IO) {
        val conn = (URL(url).openConnection() as HttpURLConnection)
        try {
            conn.connectTimeout = 8_000
            conn.readTimeout = 10_000
            conn.setRequestProperty("Range", "bytes=0-15")
            conn.setRequestProperty("Accept-Encoding", "identity")
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code from stream endpoint")
            val type = conn.contentType.orEmpty()
            val buf = ByteArray(16)
            val n = conn.inputStream.use { it.read(buf) }.coerceAtLeast(0)
            val format = sniffFormat(buf, n)
            val lower = type.lowercase()
            if (lower.contains("xml") || lower.contains("json") || lower.startsWith("text/") ||
                (format == "unknown" && !lower.startsWith("audio/") && lower != "application/octet-stream")
            ) {
                throw IOException("Server returned an error document instead of audio (check credentials)")
            }
            Probe(code, type.substringBefore(';'), code == 206, format)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw IOException(e.safeMessage())
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val ID = "subsonic"
        const val NAME = "Subsonic / Navidrome"
        private const val CLIENT = "Areopl"
        private const val API_VERSION = "1.16.1"
        private const val PROBE_TTL_MS = 5 * 60_000L

        internal fun normalizeBaseUrl(raw: String): String? {
            var s = raw.trim()
            if (s.isEmpty()) return null
            if (!s.contains("://")) s = "https://$s"
            s = s.trimEnd('/').removeSuffix("/rest").trimEnd('/')
            val uri = Uri.parse(s)
            if (uri.host.isNullOrEmpty() || (uri.scheme != "http" && uri.scheme != "https")) return null
            return s
        }
    }
}
