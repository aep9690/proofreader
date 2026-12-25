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

/** Which steps are ticked and which experiment is running. Remembered between app starts. */
internal class TodoState(
    private val form: ScanForm,
) {
    private val ticked = mutableStateMapOf<Experiment, Set<Int>>()

    /** Null until [load] is done; until then nothing can be changed. */
    private var store by mutableStateOf<SharedPreferences?>(null)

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
        Experiment.entries.forEach { ticked[it] = parseTicks(values[it.id] as? String, it.steps.size) }
        if (!form.recording) form.experiment = Experiment.entries.find { it.id == values[RUNNING] }
        store = prefs
    }

    fun isTicked(
        experiment: Experiment,
        step: Int,
    ): Boolean = step in ticked[experiment].orEmpty()

    fun isDone(experiment: Experiment): Boolean = ticked[experiment].orEmpty().size == experiment.steps.size

    fun tick(
        experiment: Experiment,
        step: Int,
    ) {
        val before = ticked[experiment].orEmpty()
        saveTicks(experiment, if (step in before) before - step else before + step)
    }

    /** Unticks everything, to do the experiment again. */
    fun clear(experiment: Experiment) = saveTicks(experiment, emptySet())

    private fun saveTicks(
        experiment: Experiment,
        steps: Set<Int>,
    ) {
        val prefs = store ?: return
        ticked[experiment] = steps
        prefs.edit { putString(experiment.id, steps.sorted().joinToString(",")) }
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

    companion object {
        private const val RUNNING = "running"

        /** Reads ticks such as "0,2"; anything that isn't one of [count] steps is ignored. */
        fun parseTicks(
            text: String?,
            count: Int,
        ): Set<Int> =
            text
                .orEmpty()
                .split(',')
                .mapNotNull { it.toIntOrNull() }
                .filter { it in 0 until count }
                .toSet()
    }
}
