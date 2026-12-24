package com.example.ytmusicbase.data

import android.content.Context
import com.example.ytmusicbase.modules.LocalFilesModule
import com.example.ytmusicbase.modules.ModuleRegistry
import com.example.ytmusicbase.modules.ModuleSettings
import com.example.ytmusicbase.modules.SubsonicModule
import com.example.ytmusicbase.modules.YouTubeModule
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.YtConfigParserImpl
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
 * Owns the single, process-wide stack:
 *
 *   HttpClient (Ktor/OkHttp) -> InnerTube -> YouTubeCipherService (hosted QuackJS)
 *                                         -> InnerTubeExtractor -> StreamRepository -> YouTubeModule
 *   ModuleSettings -> SubsonicModule, LocalFilesModule            \-> ModuleRegistry (with fallback)
 *
 * The caller owns the [HttpClient] (InnerTubeX never closes it), so [close] closes InnerTube
 * first, then the client.
 */
class AppContainer(context: Context) : AutoCloseable {

    private val appContext = context.applicationContext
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

    val settings = ModuleSettings(appContext)
    val appPrefs = AppPrefs(appContext)
    val library = LibraryStore(appContext, scope)

    val registry = ModuleRegistry(
        subsonic = SubsonicModule(httpClient, settings),
        local = LocalFilesModule(appContext, settings),
        youtube = YouTubeModule(innerTube, streams),
    )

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

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        scope.cancel()
        innerTube.close()
        httpClient.close()
    }
}
