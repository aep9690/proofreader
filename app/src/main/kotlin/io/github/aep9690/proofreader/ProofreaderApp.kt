package io.github.aep9690.proofreader

import android.app.Application
import android.os.StrictMode

/**
 * Application entry point. Keep [onCreate] nearly empty: everything here delays the first
 * frame of every cold start. Load heavy things lazily, off the main thread.
 */
class ProofreaderApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) enableStrictMode()
    }

    /**
     * Debug builds only: crash on disk or network access from the main thread, and on leaked
     * resources, so jank and leaks are caught while developing instead of by the user.
     */
    private fun enableStrictMode() {
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy
                .Builder()
                .detectAll()
                .penaltyLog()
                .penaltyDeath()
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
