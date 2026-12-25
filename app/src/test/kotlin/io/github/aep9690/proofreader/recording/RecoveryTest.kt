package io.github.aep9690.proofreader.recording

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CountDownLatch

class RecoveryTest {
    private val recovery = Recovery()
    private var runs = 0

    private class Pending(
        val stuck: Boolean = false,
    ) : RecordingFile {
        var published = false

        override fun open(): OutputStream = error("recovery must not open files")

        override fun delete() = error("recovery must not delete files")

        override fun publish() {
            if (stuck) throw IOException("stuck")
            published = true
        }
    }

    @Test
    fun aFileThatCannotBePublishedDoesNotHoldUpTheOthers() {
        val files = listOf(Pending(), Pending(stuck = true), Pending())
        assertThrows(IOException::class.java) { publishAll(files) }
        assertEquals(listOf(true, false, true), files.map { it.published })
    }

    @Test
    fun runsAgainOnlyAfterAFailure() =
        runBlocking {
            assertThrows(IOException::class.java) { runBlocking { recovery.once { throw IOException("full") } } }
            repeat(2) { recovery.once { runs++ } }
            assertEquals(1, runs)
        }

    @Test
    fun neverRunsOnceARecordingHasStarted() =
        runBlocking {
            recovery.end()
            recovery.once { runs++ }
            assertEquals(0, runs)
        }

    @Test
    fun aRecordingWaitsForARunningRecovery() =
        runBlocking {
            val started = CountDownLatch(1)
            val finish = CountDownLatch(1)
            launch(Dispatchers.IO) {
                recovery.once {
                    started.countDown()
                    finish.await()
                }
            }
            started.await()
            val recording = launch(start = CoroutineStart.UNDISPATCHED) { recovery.end() }
            val waited = !recording.isCompleted
            finish.countDown() // before the check, or a failure would hang
            assertTrue(waited)
        }
}
