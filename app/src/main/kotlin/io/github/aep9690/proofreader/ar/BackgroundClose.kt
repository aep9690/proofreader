package io.github.aep9690.proofreader.ar

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Closes ARCore sessions in the background, which can take seconds, and lets a new one wait until
 * that is done. Main thread only.
 */
internal class BackgroundClose {
    private var last: Job? = null

    /** Runs [work] off the main thread, after any close still running. */
    fun close(
        scope: CoroutineScope,
        work: () -> Unit,
    ) {
        val before = last
        last =
            scope.launch(Dispatchers.IO) {
                before?.join()
                work()
            }
    }

    /** Returns at once if nothing is being closed. */
    suspend fun await() {
        last?.join()
    }
}
