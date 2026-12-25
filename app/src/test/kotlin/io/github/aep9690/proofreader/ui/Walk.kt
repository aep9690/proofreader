package io.github.aep9690.proofreader.ui

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import io.github.aep9690.proofreader.recording.ScanType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue

/** Does what a user does on the scan page; like the app, Stop clears the mark, notes and temperatures. */
internal class Walk(
    private val experiment: Experiment,
    private val storage: FakePreferences = FakePreferences(),
) {
    val form = ScanForm()
    val todo = TodoState(form).also { runBlocking { it.load { storage.preferences } } }
    private var marked = false

    init {
        todo.start(experiment)
    }

    /** The app is closed and opened again, and the user taps Continue. */
    fun restarted() = Walk(experiment, storage)

    fun tap() {
        marked = true
    }

    fun type(
        notes: String = "",
        weight: String = "",
        air: String = "",
        dough: String = "",
    ) = listOf(form.notes to notes, form.weight to weight, form.ambientF to air, form.doughF to dough)
        .filter { (_, text) -> text.isNotEmpty() }
        .forEach { (field, text) -> field.setTextAndPlaceCursorAtEnd(text) }

    fun record(
        seconds: Int = 30,
        type: ScanType? = null,
    ) {
        type?.let { form.scanType = it }
        assertTrue(form.canRecord)
        val frames = seconds * 6
        val event =
            TestEvent.Recorded(
                form.details(checkNotNull(form.scanType)),
                seconds,
                frames,
                dropped = 0,
                jumped = false,
                markedFrames = if (marked) frames else 0,
                longestGapS = 1.0,
            )
        form.clearMomentary()
        marked = false
        todo.report(event)
    }

    fun ready() {
        form.takeMomentary()
        todo.report(TestEvent.ReadySaved)
    }

    /** Numbers of the ticked steps, counted from 1. */
    fun ticked(): List<Int> =
        todo.progress(experiment).zip(experiment.steps).mapIndexedNotNull { i, (p, step) ->
            (i + 1).takeIf { p.isTicked(step) }
        }

    /** What the phone said about the last attempt at step [number]. */
    fun problem(number: Int): String = todo.progress(experiment)[number - 1].problem.orEmpty()
}
