package io.github.aep9690.proofreader.ui

import io.github.aep9690.proofreader.recording.ScanDetails
import io.github.aep9690.proofreader.recording.ScanType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperimentTest {
    @Test
    fun idsAreStable() {
        assertEquals(
            listOf("phone_check", "known_box", "bowl_shape", "turn_bowl", "full_rise"),
            Experiment.entries.map { it.id },
        )
    }

    /** Ticks are saved with these. */
    @Test
    fun stepIdsAreStable() {
        val ids = Experiment.entries.map { test -> test.steps.joinToString(" ") { it.id } }
        val expected =
            listOf(
                "ring hide_depth fields record sideways dark_mode quick_restart ready leave not_kept " +
                    "not_kept_recording keep_again delete_recordings",
                "measure lay record",
                "scan ruler scale first_water more_water rim_width inside_depth bottom_height send_numbers",
                "tape side_1 turn side_2 full",
                "weigh start rising ready done counter outcome",
            )
        assertEquals(expected, ids)
    }

    @Test
    fun phoneCheck() =
        with(Walk(Experiment.PHONE_CHECK)) {
            tap()
            record(seconds = 10)
            // Sideways and dark mode, then a quick restart.
            tap()
            record(seconds = 40)
            record(seconds = 0)
            record(seconds = 5)
            assertEquals("", problem(4))
            assertNull(todo.unmatched)
            ready()
            todo.report(TestEvent.CameraBack)
            assertEquals(listOf(4, 8, 9), ticked())
        }

    @Test
    fun knownBox() =
        with(Walk(Experiment.KNOWN_BOX)) {
            repeat(3) {
                assertEquals(emptyList<Int>(), ticked())
                tap()
                type(notes = "20.1 x 14 x 6,5 cm")
                record()
            }
            assertEquals(listOf(3), ticked())
        }

    @Test
    fun knownBoxSaysWhatWasForgotten() =
        with(Walk(Experiment.KNOWN_BOX)) {
            tap()
            record()
            assertTrue(problem(3), "three sizes" in problem(3))
            type(notes = "20 x 14 x 6")
            record()
            assertTrue(problem(3), "the object wasn't marked" in problem(3))
            assertNull(todo.unmatched)
            tap()
            type(notes = "20 x 14 x 6")
            record(type = ScanType.RISING)
            assertEquals(Experiment.KNOWN_BOX, todo.unmatched)
        }

    @Test
    fun bowlShape() =
        with(Walk(Experiment.BOWL_SHAPE)) {
            repeat(2) { record() }
            assertEquals(listOf(1), ticked())
        }

    @Test
    fun turnedBowl() =
        with(Walk(Experiment.TURN_BOWL)) {
            tap()
            type(notes = "side 1")
            record(seconds = 15)
            assertEquals(listOf(2), ticked())
            tap()
            type(notes = "Side 2")
            record(seconds = 15)
            assertEquals(listOf(2, 4), ticked())
            tap()
            type(notes = "full")
            record()
            assertEquals(listOf(2, 4, 5), ticked())
        }

    @Test
    fun fullRise() =
        with(Walk(Experiment.FULL_RISE)) {
            type(notes = "recipe, mixed at 9:00", weight = "1090", air = "70", dough = "78")
            repeat(2) {
                tap()
                record()
            }
            assertEquals(listOf(2), ticked())
            repeat(3) {
                tap()
                type(air = "70", dough = "79")
                record(type = ScanType.RISING)
            }
            assertEquals(listOf(2, 3), ticked())
            ready()
            repeat(2) {
                tap()
                record(type = ScanType.DONE)
            }
            assertEquals(listOf(2, 3, 4, 5), ticked())
            tap()
            type(notes = "on counter")
            record(type = ScanType.OTHER)
            assertEquals(listOf(2, 3, 4, 5, 6), ticked())
        }

    @Test
    fun fullRiseNeedsItsNumbers() =
        with(Walk(Experiment.FULL_RISE)) {
            tap()
            record()
            assertTrue(problem(2), "weight" in problem(2))
            type(weight = "1090")
            tap()
            record()
            assertTrue(problem(2), "temperature" in problem(2))
            tap()
            type(dough = "79")
            record(type = ScanType.RISING)
            assertTrue(problem(3), "air" in problem(3))
        }

    @Test
    fun aRejectedScanSaysWhatToTypeAgain() {
        with(Walk(Experiment.FULL_RISE)) {
            val typed = { type(notes = "recipe", weight = "1090", air = "70", dough = "78") }
            typed()
            tap()
            record(seconds = 9)
            assertEquals("only 9 s; record at least 25 s. $RETYPE", problem(2))
            typed()
            tap()
            record()
            // The second needs no typing.
            tap()
            record(seconds = 9)
            assertEquals("only 9 s; record at least 25 s", problem(2))
        }
        with(Walk(Experiment.TURN_BOWL)) {
            type(notes = "side 1")
            record()
            assertTrue(problem(2), problem(2).endsWith(RETYPE))
        }
        with(Walk(Experiment.BOWL_SHAPE)) {
            record(seconds = 9)
            assertEquals("only 9 s; record at least 25 s", problem(1))
        }
    }

    @Test
    fun nothingToTypeAgainIfStopClearedNothing() {
        val step = Experiment.FULL_RISE.steps[2]
        val stoppedAtOnce = good.copy(details = ScanDetails(ScanType.RISING), seconds = 0, frames = 0)
        assertEquals(
            "only 0 s; record at least 25 s",
            Progress().after(stoppedAtOnce.copy(cleared = false), step).problem,
        )
        assertEquals("only 0 s; record at least 25 s. $RETYPE", Progress().after(stoppedAtOnce, step).problem)
    }

    @Test
    fun aTickByHandShowsThePhonesCount() {
        val check = checkNotNull(Experiment.FULL_RISE.steps[2].check)
        val line = checkedBy(check, Progress(passes = 1, byHand = true), ticked = true)
        assertEquals("Ticked by you · phone counted 1 of 3", line)
    }

    @Test
    fun poorRecordingsSayWhatWasWrong() {
        val step = Experiment.FULL_RISE.steps[4]
        val poor =
            mapOf(
                good.copy(jumped = true) to "jumped",
                good.copy(seconds = 9) to "only 9 s",
                good.copy(frames = 60) to "too little depth",
                good.copy(longestGapS = 7.4) to "no depth for 7 s",
                good.copy(dropped = 30) to "fast enough",
                good.copy(markedFrames = 89) to "the dough wasn't marked",
                good.copy(saved = false) to "saved",
            )
        for ((scan, reason) in poor) {
            val after = Progress(passes = 1).after(scan, step)
            assertEquals(1, after.passes)
            assertTrue("$reason: ${after.problem}", after.problem.orEmpty().contains(reason))
        }
        assertNull(Progress(problem = "x").after(good, step).problem)
    }

    @Test
    fun losingTheMarkAtTheEndIsFine() {
        val step = Experiment.FULL_RISE.steps[4]
        assertEquals(Progress(passes = 1), Progress().after(good.copy(markedFrames = 90), step))
    }

    @Test
    fun theUserHasTheLastWord() {
        val step = Experiment.FULL_RISE.steps[4]
        val byHand = Progress(passes = 1, problem = "jumped").toggled(step)
        assertTrue(byHand.isTicked(step))
        assertEquals(byHand, byHand.after(good.copy(jumped = true), step))
        assertEquals(Progress(passes = 1), byHand.toggled(step))
        assertEquals(Progress(passes = 2), byHand.after(good, step).toggled(step))
        val byPhone = Progress(passes = 2)
        assertTrue(byPhone.isTicked(step))
        assertEquals(Progress(), byPhone.toggled(step))
        assertFalse(Progress().isTicked(Step("id", "no check")))
    }

    @Test
    fun progressIsRemembered() {
        val steps = listOf(Progress(), Progress(passes = 2, problem = "x"), Progress(passes = 1, byHand = true))
        val abc = listOf("a", "b", "c").map { Step(it, "") }
        val saved = Progress.save(abc, steps)
        assertEquals("a:0,b:2,c:1h", saved)
        assertEquals(listOf(Progress(), Progress(2), Progress(1, byHand = true)), Progress.load(saved, abc))
        // Steps moved, one new and one gone.
        val changed = listOf("c", "new", "b").map { Step(it, "") }
        assertEquals(listOf(Progress(1, byHand = true), Progress(), Progress(2)), Progress.load(saved, changed))
        assertEquals(listOf(Progress(), Progress(), Progress()), Progress.load("a:x,b:-3,7", abc))
        assertEquals(listOf(Progress(), Progress(), Progress()), Progress.load(null, abc, listOf("a", "b")))
    }

    @Test
    fun opensAtTheStepInProgress() {
        val rise = Experiment.FULL_RISE

        fun current(saved: String) = currentStep(rise.steps, Progress.load(saved, rise.steps, rise.oldStepOrder))
        assertNull(current(""))
        assertNull(current("0h,2,3,1,2,1,0h"))
        assertEquals(1, current("0h"))
        assertEquals(2, current("0h,2,1"))
        // Begun, although an earlier step was never ticked.
        assertEquals(2, current("0,2,1"))
        assertEquals(0, current("0,2,3"))
        val failed = List(3) { Progress(problem = "only 9 s".takeIf { _ -> it == 1 }) }
        assertEquals(1, currentStep(Experiment.FULL_RISE.steps.take(3), failed))
    }

    private companion object {
        val good =
            TestEvent.Recorded(
                ScanDetails(ScanType.DONE),
                seconds = 32,
                frames = 179, // the slowest good recording of 2026-12-24
                dropped = 0,
                jumped = false,
                markedFrames = 179,
                longestGapS = 2.4,
            )
    }
}
