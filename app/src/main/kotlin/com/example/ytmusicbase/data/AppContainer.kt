package com.example.ytmusicbase.data

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.pages.SearchFilter
import com.metrolist.innertubex.pages.SongItem
import com.metrolist.innertubex.pages.searchPage
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Owns the single, process-wide InnerTubeX stack:
 *
 *   HttpClient (Ktor/OkHttp)  ->  InnerTube  ->  YouTubeCipherService (hosted QuackJS)
 *                                            ->  InnerTubeExtractor  ->  StreamRepository
 *
 * The caller owns the [HttpClient] (InnerTubeX never closes it), so [close] closes InnerTube
 * first, then the client.
 */
class AppContainer : AutoCloseable {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val closed = AtomicBoolean(false)

    val httpClient: HttpClient = HttpClient(OkHttp) {
        install(HttpTimeout) {
            requestTimeoutMillis = 60_000
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 15_000
        }
    }

    val innerTube: InnerTube = InnerTube(httpClient = httpClient)

    private val configStore = RemotePlayerConfigStore(
        httpClient = httpClient,
        repository = PlayerConfigRepository.disabled(),
    )
    private val cipher = YouTubeCipherService(httpClient, configStore)
    private val extractor = InnerTubeExtractor(
        configParser = YtConfigParserImpl(httpClient, innerTube, configStore, cipherService = cipher),
        cipherService = cipher,
        innerTube = innerTube,
    )

    val streams = StreamRepository(extractor)

    /** Best effort: fetches the player config and compiles the player code ahead of time. */
    fun prewarm() {
        scope.launch {
            try {
                extractor.prewarm()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Extraction will retry the same work on demand, so a failed prewarm is harmless.
            }
        }
    }

    suspend fun searchSongs(query: String): List<SongItem> =
        innerTube.searchPage(query, SearchFilter.SONGS).items
            .filterIsInstance<SongItem>()
            .distinctBy { it.id }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        scope.cancel()
        innerTube.close()
        httpClient.close()
    }
}
