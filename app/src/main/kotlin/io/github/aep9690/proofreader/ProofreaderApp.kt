package io.github.aep9690.proofreader

import android.app.Application
import android.os.StrictMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Application entry point. Keep [onCreate] nearly empty: everything here delays the first
 * frame of every cold start. Load heavy things lazily, off the main thread.
 */
class ProofreaderApp : Application() {
    /**
     * Lives as long as the process: for work that must finish even if the screen goes away,
     * such as closing a recording's files.
     */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) enableStrictMode()
    }

    /**
     * Debug builds only: flash the screen red and log on disk or network access from the main
     * thread, and log leaked resources, so jank and leaks show up while developing. (Not
     * penaltyDeath: ARCore and the GPU driver do some I/O on the main thread themselves.)
     */
    private fun enableStrictMode() {
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy
                .Builder()
                .detectAll()
                .penaltyLog()
                .penaltyFlashScreen()
                .build(),
        )
        StrictMode.setVmPolicy(
            StrictMode.VmPolicy
                .Builder()
                .detectLeakedClosableObjects()
                .detectLeakedRegistrationObjects()
                .detectActivityLeaks()
                .penaltyLog()
                .build(),
        )
    }
}
