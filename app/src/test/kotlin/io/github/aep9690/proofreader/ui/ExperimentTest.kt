package io.github.aep9690.proofreader.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ExperimentTest {
    @Test
    fun idsAreStable() {
        assertEquals(
            listOf("phone_check", "known_box", "turn_bowl", "bowl_shape", "full_rise"),
            Experiment.entries.map { it.id },
        )
    }

    @Test
    fun ticksIgnoreWhatIsNotAStep() {
        assertEquals(setOf(0, 2), TodoState.parseTicks("0,2,7,-1,x", 3))
        assertEquals(emptySet<Int>(), TodoState.parseTicks("", 3))
        assertEquals(emptySet<Int>(), TodoState.parseTicks(null, 3))
    }
}
