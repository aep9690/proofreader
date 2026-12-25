package io.github.aep9690.proofreader.recording

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Runs the recovery of unfinished recordings once per process, and never after the first
 * recording has started: that one's files look unfinished too.
 */
internal class Recovery {
    private val lock = Mutex()
    private var over = false

    /** Runs [work] unless it has succeeded before or a recording has started. */
    suspend fun once(work: () -> Unit) =
        lock.withLock {
            if (!over) work()
            over = true
        }

    /** Call before creating a recording's files; waits for a recovery that is running. */
    suspend fun end() = lock.withLock { over = true }
}
