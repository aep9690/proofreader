package io.github.aep9690.proofreader.ui

import io.github.aep9690.proofreader.recording.ScanDetails
import io.github.aep9690.proofreader.recording.ScanType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TodoStateTest {
    private val storage = FakePreferences()

    private fun TodoState.loaded() = also { runBlocking { it.load { storage.preferences } } }

    private fun emptyBowl(experiment: Experiment?) =
        TestEvent.Recorded(
            ScanDetails(ScanType.EMPTY_BOWL, experiment = experiment?.id),
            seconds = 30,
            frames = 180,
            dropped = 0,
            jumped = false,
            markedFrames = 0,
            longestGapS = 1.0,
        )

    @Test
    fun eventsBeforeLoadingCount() {
        storage.saved += mapOf("running" to "phone_check", "bowl_shape" to "1,0,0,0,0,0")
        val todo = TodoState(ScanForm())
        todo.report(TestEvent.ReadySaved)
        todo.report(emptyBowl(Experiment.BOWL_SHAPE))
        assertFalse(todo.canChange)
        todo.loaded()
        assertEquals(1, todo.progress(Experiment.PHONE_CHECK)[4].passes)
        assertEquals(2, todo.progress(Experiment.BOWL_SHAPE)[0].passes)
        assertEquals("2,0,0,0,0,0", storage.saved["bowl_shape"])
    }

    @Test
    fun recordingCountsForTheTestItWasFiledUnder() {
        val todo = TodoState(ScanForm()).loaded()
        todo.start(Experiment.FULL_RISE)
        todo.report(emptyBowl(Experiment.BOWL_SHAPE))
        assertEquals(1, todo.progress(Experiment.BOWL_SHAPE)[0].passes)
        assertNull(todo.unmatched)
        todo.stop()
        todo.report(emptyBowl(null))
        assertEquals(1, todo.progress(Experiment.BOWL_SHAPE)[0].passes)
        assertNull(todo.unmatched)
    }

    @Test
    fun saysWhenARecordingMatchedNoStep() {
        val todo = TodoState(ScanForm()).loaded()
        todo.report(emptyBowl(Experiment.KNOWN_BOX))
        assertEquals(Experiment.KNOWN_BOX, todo.unmatched)
        todo.report(TestEvent.ReadySaved)
        assertEquals(Experiment.KNOWN_BOX, todo.unmatched)
        // Matches a step, though not well enough to count.
        todo.report(emptyBowl(Experiment.BOWL_SHAPE).copy(jumped = true))
        assertNull(todo.unmatched)
    }

    @Test
    fun restartKeepsTheTestAndThePhonesCount() {
        val before = Walk(Experiment.BOWL_SHAPE, storage)
        before.record()
        before.todo.toggle(Experiment.BOWL_SHAPE, 0)
        assertEquals(listOf(1), before.ticked())

        val form = ScanForm()
        val todo = TodoState(form).loaded()
        assertEquals(Experiment.BOWL_SHAPE, todo.running)
        assertTrue(todo.progress(Experiment.BOWL_SHAPE)[0].byHand)
        todo.toggle(Experiment.BOWL_SHAPE, 0)
        assertEquals(Progress(passes = 1), todo.progress(Experiment.BOWL_SHAPE)[0])
        todo.stop()
        assertNull(TodoState(ScanForm()).loaded().running)
    }

    @Test
    fun continuePicksTheTypeOnlyIfNoneIsChosen() {
        val walk = Walk(Experiment.FULL_RISE, storage)
        assertEquals(ScanType.START, walk.form.scanType)
        assertEquals(ScanType.START, walk.restarted().form.scanType)
        walk.todo.toggle(Experiment.FULL_RISE, 1)
        val later = walk.restarted()
        assertEquals(ScanType.RISING, later.form.scanType)
        later.form.scanType = ScanType.DONE
        later.todo.start(Experiment.FULL_RISE)
        assertEquals(ScanType.DONE, later.form.scanType)
    }

    @Test
    fun nothingChangesDuringARecording() {
        val walk = Walk(Experiment.BOWL_SHAPE, storage)
        walk.form.recording = true
        walk.todo.start(Experiment.FULL_RISE)
        walk.todo.stop()
        assertEquals(Experiment.BOWL_SHAPE, walk.todo.running)
        assertEquals(ScanType.EMPTY_BOWL, walk.form.scanType)
    }

    @Test
    fun startingOverClearsEverything() {
        val walk = Walk(Experiment.BOWL_SHAPE, storage)
        walk.record()
        walk.record(type = ScanType.OTHER)
        assertEquals(Experiment.BOWL_SHAPE, walk.todo.unmatched)
        walk.todo.clear(Experiment.BOWL_SHAPE)
        assertNull(walk.todo.unmatched)
        assertEquals("0,0,0,0,0,0", storage.saved["bowl_shape"])
    }
}
