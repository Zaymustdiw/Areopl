package com.example.ytmusicbase

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.example.ytmusicbase.data.AppContainer
import com.example.ytmusicbase.data.ArtworkInterceptor

class MusicApp : Application(), SingletonImageLoader.Factory {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // Fetch the player config and compile the player code (QuackJS) before the first play.
        container.prewarm()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(ArtworkInterceptor())
                add(OkHttpNetworkFetcherFactory())
            }
            .crossfade(true)
            .build()

    // Only called on emulated devices. On real devices the OS simply ends the process, which
    // releases the sockets; every long-lived coroutine is also tied to the container's scope.
    override fun onTerminate() {
        container.close()
        super.onTerminate()
    }
}
