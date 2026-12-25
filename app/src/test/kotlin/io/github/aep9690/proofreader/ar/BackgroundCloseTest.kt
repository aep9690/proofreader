package io.github.aep9690.proofreader.ar

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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

    @Test
    fun aCloseThatHangsIsGivenUpOn() =
        runBlocking {
            val hung = CountDownLatch(1)
            val closer = BackgroundClose(limitMs = 1)
            closer.close(scope) { hung.await() }
            withTimeout(LONG_MS) { closer.await() } // without a limit it would hang here
            val next = CountDownLatch(1)
            closer.close(scope) { next.countDown() }
            val ran = next.await(LONG_MS, TimeUnit.MILLISECONDS)
            hung.countDown()
            assertTrue(ran)
        }

    @Test
    fun leavingTheAppEndsTheWaitButNotTheClose() =
        runBlocking {
            val slow = CountDownLatch(1)
            closer.close(scope) { slow.await() }
            val left = launch(start = CoroutineStart.UNDISPATCHED) { closer.await() }
            left.cancelAndJoin()
            val back = launch(start = CoroutineStart.UNDISPATCHED) { closer.await() }
            val waits = !back.isCompleted
            slow.countDown()
            assertTrue(waits)
        }

    private companion object {
        const val LONG_MS = 10_000L
        const val SHORT_MS = 50L
    }
}
