package io.github.aep9690.proofreader.ar

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Closes ARCore sessions in the background, which can take seconds, and lets a new one wait until
 * that is done. Main thread only.
 */
internal class BackgroundClose(
    private val limitMs: Long = LIMIT_MS,
) {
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

    /**
     * Returns at once if nothing is being closed. Gives up on a close that takes too long: ARCore
     * allows a new session meanwhile, and the camera must not stay off forever.
     */
    suspend fun await() {
        withTimeoutOrNull(limitMs) { last?.join() }
        // Done or given up on; either way, the next close and the next session needn't wait for it.
        last = null
    }

    private companion object {
        const val LIMIT_MS = 10_000L
    }
}
