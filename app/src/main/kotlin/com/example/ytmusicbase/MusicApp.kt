package com.example.ytmusicbase

import android.app.Application
import com.example.ytmusicbase.data.AppContainer

class MusicApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // Fetch the player config and compile the player code (QuackJS) before the first play.
        container.prewarm()
    }

    // Only called on emulated devices. On real devices the OS simply ends the process, which
    // releases the sockets; every long-lived coroutine is also tied to the container's scope.
    override fun onTerminate() {
        container.close()
        super.onTerminate()
    }
}
