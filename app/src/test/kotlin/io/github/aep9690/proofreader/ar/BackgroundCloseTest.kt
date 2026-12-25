package io.github.aep9690.proofreader.ar

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch

class BackgroundCloseTest {
    private val closer = BackgroundClose()
    private val scope = CoroutineScope(Dispatchers.Default)

    @Test
    fun aNewSessionWaitsForEveryCloseBeforeIt() =
        runBlocking {
            val slow = CountDownLatch(1)
            val closed = mutableListOf<Int>()
            // Returning here at all shows that close() doesn't block.
            closer.close(scope) {
                slow.await()
                closed += 1
            }
            closer.close(scope) { closed += 2 }
            val waiting = launch(start = CoroutineStart.UNDISPATCHED) { closer.await() }
            Thread.sleep(SHORT_MS)
            assertFalse(waiting.isCompleted)
            assertTrue(closed.isEmpty())
            slow.countDown()
            waiting.join()
            assertEquals(listOf(1, 2), closed)
        }

    @Test
    fun withNothingToCloseItContinuesAtOnce() =
        runBlocking {
            assertTrue(launch(start = CoroutineStart.UNDISPATCHED) { closer.await() }.isCompleted)
        }

    private companion object {
        const val SHORT_MS = 50L
    }
}
