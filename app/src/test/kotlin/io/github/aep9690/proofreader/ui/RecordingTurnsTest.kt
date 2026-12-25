package io.github.aep9690.proofreader.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingTurnsTest {
    private val turns = RecordingTurns()

    @Test
    fun filesOfAStoppedRecordingAreNotUsedForTheNext() {
        val first = turns.start()
        assertTrue(turns.isRunning(first))
        turns.stop()
        assertFalse(turns.isRunning(first))
        val second = turns.start()
        assertFalse(turns.isRunning(first))
        assertTrue(turns.isRunning(second))
    }

    @Test
    fun aLateFailureDoesNotStopTheNextRecording() {
        val first = turns.start()
        turns.stop()
        val second = turns.start()
        turns.failed(first)
        assertTrue(turns.recording)
        turns.failed(second)
        assertFalse(turns.recording)
    }
}
