package io.github.aep9690.proofreader.ui

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import io.github.aep9690.proofreader.recording.ScanType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Progress of the tests, and which one is running. Remembered between app starts. Main thread only. */
internal class TodoState(
    val form: ScanForm,
) {
    private val steps = mutableStateMapOf<Experiment, List<Progress>>()

    /** Null until [load] is done; until then nothing can be changed. */
    private var store by mutableStateOf<SharedPreferences?>(null)

    val loaded: Boolean get() = store != null

    /** What happened before [load] was done. */
    private val early = mutableListOf<TestEvent>()

    /** The experiment the last recording was filed under, if none of its steps asked for such a recording. */
    var unmatched by mutableStateOf<Experiment?>(null)
        private set

    /** The experiment new recordings belong to. */
    val running: Experiment? get() = form.experiment

    /** Changing the experiment during a recording would file it under the wrong one. */
    val canChange: Boolean get() = store != null && !form.recording

    /** [open] and reading the file block, so they run off the main thread. */
    suspend fun load(open: () -> SharedPreferences) {
        if (store != null) return
        val (prefs, values) =
            withContext(Dispatchers.IO) {
                val prefs = open()
                prefs to prefs.all
            }
        Experiment.entries.forEach { steps[it] = Progress.load(values[it.id] as? String, it.steps, it.oldStepOrder) }
        form.experiment = Experiment.entries.find { it.id == values[RUNNING] }
        store = prefs
        early.forEach(::report)
        early.clear()
    }

    fun progress(experiment: Experiment): List<Progress> = steps[experiment] ?: Progress.load(null, experiment.steps)

    /** How many steps are ticked. */
    fun ticked(experiment: Experiment): Int =
        progress(experiment).zip(experiment.steps).count { (p, step) -> p.isTicked(step) }

    fun toggle(
        experiment: Experiment,
        step: Int,
    ) = save(
        experiment,
        progress(experiment).mapIndexed { i, p -> if (i == step) p.toggled(experiment.steps[i]) else p },
    )

    /** Starts the experiment over. */
    fun clear(experiment: Experiment) {
        if (unmatched == experiment) unmatched = null
        save(experiment, Progress.load(null, experiment.steps))
    }

    /**
     * Lets an experiment's checks judge what happened: the one a recording was filed under, which
     * may have ended while the files were being written, or else the running one.
     */
    fun report(event: TestEvent) {
        if (store == null) {
            early += event
            return
        }
        val id = if (event is TestEvent.Recorded) event.details.experiment else running?.id
        val experiment = Experiment.entries.find { it.id == id } ?: return
        if (event is TestEvent.Recorded) {
            unmatched = experiment.takeIf { it.steps.none { step -> step.check?.claims(event) == true } }
        }
        save(experiment, progress(experiment).zip(experiment.steps) { p, step -> p.after(event, step) })
    }

    private fun save(
        experiment: Experiment,
        progress: List<Progress>,
    ) {
        val prefs = store ?: return
        steps[experiment] = progress
        prefs.edit { putString(experiment.id, Progress.save(experiment.steps, progress)) }
    }

    /** Starts [experiment], or carries on with it: then a scan type already chosen stays. */
    fun start(experiment: Experiment) {
        val type = nextScanType(experiment)
        if (experiment == running) {
            form.scanType = form.scanType ?: type
        } else if (canChange) {
            form.scanType = type
            run(experiment)
        }
    }

    /** What the next open step asks for: after a restart in mid-rise, Start would be wrong. */
    private fun nextScanType(experiment: Experiment): ScanType =
        progress(experiment)
            .zip(experiment.steps)
            .firstNotNullOfOrNull { (p, step) -> step.check?.scanType.takeUnless { p.isTicked(step) } }
            ?: experiment.scanType

    fun stop() {
        if (canChange) run(null)
    }

    private fun run(experiment: Experiment?) {
        form.experiment = experiment
        store?.edit { putString(RUNNING, experiment?.id) }
    }

    private companion object {
        const val RUNNING = "running"
    }
}
