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
        storage.saved += mapOf("running" to "phone_check", "bowl_shape" to "scan:1")
        val todo = TodoState(ScanForm())
        todo.report(TestEvent.ReadySaved)
        todo.report(emptyBowl(Experiment.BOWL_SHAPE))
        assertFalse(todo.canChange)
        todo.loaded()
        assertEquals(1, todo.progress(Experiment.PHONE_CHECK)[7].passes)
        assertEquals(2, todo.progress(Experiment.BOWL_SHAPE)[0].passes)
        assertTrue(storage.saved["bowl_shape"].orEmpty().startsWith("scan:2,ruler:0,"))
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

    /** Ids of the ticked steps. */
    private fun TodoState.tickedIds(experiment: Experiment) =
        progress(experiment).zip(experiment.steps).filter { (p, step) -> p.isTicked(step) }.map { (_, step) -> step.id }

    @Test
    fun eachOldTickGoesToItsOwnStep() {
        // Written out here, to notice a mistake in oldStepOrder. "" is a step that is gone.
        val old =
            mapOf(
                Experiment.PHONE_CHECK to listOf("ring", "hide_depth", "fields", "record", "ready", "leave", ""),
                Experiment.KNOWN_BOX to listOf("measure", "lay", "record"),
                Experiment.BOWL_SHAPE to listOf("scan", "scale", "first_water", "more_water", "rim_width", ""),
                Experiment.TURN_BOWL to listOf("tape", "side_1", "turn", "side_2", "full"),
                Experiment.FULL_RISE to listOf("weigh", "start", "rising", "ready", "done", "counter", "outcome"),
            )
        assertEquals(Experiment.entries.toSet(), old.keys)
        for ((test, ids) in old) {
            ids.forEachIndexed { position, id ->
                storage.saved[test.id] = ids.indices.joinToString(",") { if (it == position) "0h" else "0" }
                val ticked = TodoState(ScanForm()).loaded().tickedIds(test)
                assertEquals("${test.id} $position", listOf(id).filter { it.isNotEmpty() }, ticked)
            }
        }
    }

    @Test
    fun ticksOfTheFirstReleaseStayWithTheirSteps() {
        storage.saved +=
            mapOf(
                "phone_check" to "0h,0,0h,1,1,1h,0h",
                "known_box" to "0h,0,2",
                "bowl_shape" to "1,0h,0h,0,0h,0h",
                "turn_bowl" to "0h,1,0,0,1h",
                "full_rise" to "0h,2,1,0,2,0,0h",
            )

        fun check(todo: TodoState) {
            assertEquals(
                listOf("ring", "fields", "record", "ready", "leave"),
                todo.tickedIds(Experiment.PHONE_CHECK),
            )
            assertEquals(listOf("measure"), todo.tickedIds(Experiment.KNOWN_BOX))
            assertEquals(Progress(passes = 2), todo.progress(Experiment.KNOWN_BOX)[2])
            // The last steps cover more than the ones ticked then, so they are open.
            assertEquals(listOf("scale", "first_water", "rim_width"), todo.tickedIds(Experiment.BOWL_SHAPE))
            assertEquals(Progress(passes = 1), todo.progress(Experiment.BOWL_SHAPE)[0])
            assertEquals(listOf("tape", "side_1", "full"), todo.tickedIds(Experiment.TURN_BOWL))
            assertEquals(listOf("weigh", "start", "done", "outcome"), todo.tickedIds(Experiment.FULL_RISE))
        }
        val todo = TodoState(ScanForm()).loaded()
        check(todo)
        // Two toggles change nothing, but save the new way.
        Experiment.entries.forEach { test ->
            val open = todo.progress(test).zip(test.steps).indexOfFirst { (p, step) -> !p.isTicked(step) }
            repeat(2) { todo.toggle(test, open) }
            assertTrue(':' in storage.saved[test.id].orEmpty())
        }
        check(TodoState(ScanForm()).loaded())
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
        walk.form.turns.start()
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
        assertTrue(walk.todo.progress(Experiment.BOWL_SHAPE).all { it == Progress() })
        assertFalse(storage.saved["bowl_shape"].orEmpty().contains(Regex(":[1-9]|:0h")))
    }
}
