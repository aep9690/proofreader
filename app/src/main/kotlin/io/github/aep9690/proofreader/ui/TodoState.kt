package io.github.aep9690.proofreader.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Progress of the tests, and which one is running. Remembered between app starts. Main thread only. */
internal class TodoState(
    private val form: ScanForm,
) {
    private val steps = mutableStateMapOf<Experiment, List<Progress>>()

    /** Null until [load] is done; until then nothing can be changed. */
    private var store by mutableStateOf<SharedPreferences?>(null)

    /** What happened before [load] was done. */
    private val early = mutableListOf<TestEvent>()

    /** The experiment new recordings belong to. */
    val running: Experiment? get() = form.experiment

    /** Changing the experiment during a recording would file it under the wrong one. */
    val canChange: Boolean get() = store != null && !form.recording

    suspend fun load(context: Context) {
        if (store != null) return
        val (prefs, values) =
            withContext(Dispatchers.IO) {
                val prefs = context.getSharedPreferences("todo", Context.MODE_PRIVATE)
                prefs to prefs.all // waits for the file, so not on the main thread
            }
        Experiment.entries.forEach { steps[it] = Progress.load(values[it.id] as? String, it.steps.size) }
        form.experiment = Experiment.entries.find { it.id == values[RUNNING] }
        store = prefs
        early.forEach(::report)
        early.clear()
    }

    fun progress(experiment: Experiment): List<Progress> =
        steps[experiment] ?: Progress.load(null, experiment.steps.size)

    fun toggle(
        experiment: Experiment,
        step: Int,
    ) = save(
        experiment,
        progress(experiment).mapIndexed { i, p -> if (i == step) p.toggled(experiment.steps[i]) else p },
    )

    /** Starts the experiment over. */
    fun clear(experiment: Experiment) = save(experiment, Progress.load(null, experiment.steps.size))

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
        save(experiment, progress(experiment).zip(experiment.steps) { p, step -> p.after(event, step) })
    }

    private fun save(
        experiment: Experiment,
        progress: List<Progress>,
    ) {
        val prefs = store ?: return
        steps[experiment] = progress
        prefs.edit { putString(experiment.id, Progress.save(progress)) }
    }

    fun start(experiment: Experiment) {
        if (!canChange) return
        experiment.scanType?.let { form.scanType = it }
        run(experiment)
    }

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
