package io.github.aep9690.proofreader.ui

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenTest {
    @Test
    fun backGoesUpOneLevel() {
        val fromTest = generateSequence<Screen>(Screen.Test(Experiment.FULL_RISE)) { it.parent }.toList()
        assertEquals(
            listOf(Screen.Test(Experiment.FULL_RISE), Screen.Todo, Screen.Settings, Screen.Scan),
            fromTest,
        )
        assertEquals(listOf(3, 2, 1, 0), fromTest.map { it.depth })
    }

    @Test
    fun theOpenScreenIsRemembered() {
        for (screen in Screen.all()) {
            val saved = with(Screen.Saver) { SaverScope { true }.save(screen) }
            assertEquals(screen, Screen.Saver.restore(checkNotNull(saved)))
        }
        assertNull(Screen.Saver.restore("gone"))
    }

    @Test
    fun listShowsHowFarEachTestIs() =
        with(Walk(Experiment.BOWL_SHAPE)) {
            todo.toggle(Experiment.KNOWN_BOX, 0)
            Experiment.PHONE_CHECK.steps.indices
                .forEach { todo.toggle(Experiment.PHONE_CHECK, it) }
            assertEquals(
                listOf("Done", "1 of 3", "Running", "0 of 5", "0 of 7"),
                Experiment.entries.map { status(todo, it) },
            )
        }

    @Test
    fun runningIsFirstAndDoneIsLast() {
        val done = setOf(Experiment.PHONE_CHECK, Experiment.BOWL_SHAPE)
        val (phone, box, bowl, turn, rise) = Experiment.entries
        assertEquals(listOf(rise, box, turn, phone, bowl), listOrder(rise) { it in done })
        assertEquals(listOf(bowl, box, turn, rise, phone), listOrder(bowl) { it in done })
        assertEquals(listOf(box, turn, rise, phone, bowl), listOrder(null) { it in done })
    }
}
