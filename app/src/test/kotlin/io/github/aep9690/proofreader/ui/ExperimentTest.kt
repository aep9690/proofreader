package io.github.aep9690.proofreader.ui

import io.github.aep9690.proofreader.recording.ScanDetails
import io.github.aep9690.proofreader.recording.ScanType
import io.github.aep9690.proofreader.recording.Temperatures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperimentTest {
    private val measured = Temperatures(ambientC = 21.0, doughC = 26.0)

    private fun recorded(
        type: ScanType,
        notes: String = "",
        weight: Double? = null,
        temperatures: Temperatures = Temperatures(),
    ) = TestEvent.Recorded(
        ScanDetails(type, notes, weight, temperatures),
        seconds = 32,
        frames = 179, // the slowest good recording of 2026-12-24
        dropped = 0,
        jumped = false,
        marked = true,
    )

    /** Which steps are ticked after [events], counted from 1. */
    private fun ticked(
        experiment: Experiment,
        vararg events: TestEvent,
    ): List<Int> {
        var progress = Progress.load(null, experiment.steps.size)
        for (event in events) progress = progress.zip(experiment.steps) { p, step -> p.after(event, step) }
        return progress.zip(experiment.steps).mapIndexedNotNull { i, (p, step) -> (i + 1).takeIf { p.isTicked(step) } }
    }

    @Test
    fun idsAreStable() {
        assertEquals(
            listOf("phone_check", "known_box", "bowl_shape", "turn_bowl", "full_rise"),
            Experiment.entries.map { it.id },
        )
    }

    @Test
    fun phoneCheckTicksWhatThePhoneSees() {
        assertEquals(
            listOf(4, 5, 6, 7),
            ticked(
                Experiment.PHONE_CHECK,
                recorded(ScanType.OTHER),
                TestEvent.ReadySaved,
                TestEvent.CameraBack,
                TestEvent.Recovered,
            ),
        )
    }

    @Test
    fun boxNeedsThreeRecordingsWithItsSizes() {
        val good = recorded(ScanType.OTHER, "20.1 x 14 x 6,5 cm")
        assertEquals(emptyList<Int>(), ticked(Experiment.KNOWN_BOX, good, good, recorded(ScanType.OTHER, "20 cm")))
        assertEquals(listOf(3), ticked(Experiment.KNOWN_BOX, good, good, good))
    }

    @Test
    fun turnedBowlIsToldApartByTheNotes() {
        assertEquals(listOf(2), ticked(Experiment.TURN_BOWL, recorded(ScanType.OTHER, "Side 1")))
        assertEquals(listOf(4), ticked(Experiment.TURN_BOWL, recorded(ScanType.OTHER, "side 2")))
        assertEquals(listOf(5), ticked(Experiment.TURN_BOWL, recorded(ScanType.OTHER, "full")))
        assertEquals(emptyList<Int>(), ticked(Experiment.TURN_BOWL, recorded(ScanType.OTHER)))
    }

    @Test
    fun wholeRise() {
        val start = recorded(ScanType.START, "recipe", 1090.0, measured)
        val rising = recorded(ScanType.RISING, temperatures = measured)
        val done = recorded(ScanType.DONE)
        val counter = recorded(ScanType.OTHER, "on counter")
        assertEquals(
            listOf(2, 3, 4, 5, 6),
            ticked(
                Experiment.FULL_RISE,
                start,
                start,
                rising,
                rising,
                rising,
                TestEvent.ReadySaved,
                done,
                done,
                counter,
            ),
        )
        assertEquals(emptyList<Int>(), ticked(Experiment.FULL_RISE, start, recorded(ScanType.START, "no weight")))
    }

    @Test
    fun poorRecordingsSayWhatWasWrong() {
        val good = recorded(ScanType.EMPTY_BOWL)
        val step = Experiment.BOWL_SHAPE.steps.first()
        val poor =
            mapOf(
                good.copy(jumped = true) to "jumped",
                good.copy(seconds = 9) to "only 9 s",
                good.copy(frames = 60) to "too little depth",
                good.copy(dropped = 30) to "fast enough",
                good.copy(marked = false) to "tap it",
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
    fun theUserHasTheLastWord() {
        val step = Experiment.BOWL_SHAPE.steps.first()
        val byHand = Progress(passes = 1, problem = "jumped").toggled(step)
        assertTrue(byHand.isTicked(step))
        assertEquals(byHand, byHand.after(recorded(ScanType.EMPTY_BOWL).copy(jumped = true), step))
        val byPhone = Progress(passes = 2)
        assertTrue(byPhone.isTicked(step))
        assertEquals(Progress(), byPhone.toggled(step))
        assertFalse(Progress().isTicked(Step("no check")))
    }

    @Test
    fun progressIsRemembered() {
        val steps = listOf(Progress(), Progress(passes = 2, problem = "x"), Progress(passes = 1, byHand = true))
        assertEquals("0,2,h", Progress.save(steps))
        assertEquals(
            listOf(Progress(), Progress(2), Progress(byHand = true), Progress()),
            Progress.load("0,2,h", 4),
        )
        assertEquals(listOf(Progress(), Progress()), Progress.load("x,-3,7", 2))
    }
}
