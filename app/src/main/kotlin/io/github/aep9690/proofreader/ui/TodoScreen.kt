package io.github.aep9690.proofreader.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** The list of tests. */
@Composable
internal fun TodoScreen(
    todo: TodoState,
    onBack: () -> Unit,
    onOpen: (Experiment) -> Unit,
    modifier: Modifier = Modifier,
) {
    Cover("To do", onBack, modifier) {
        Column(Modifier.padding(top = 12.dp).verticalScroll(rememberScrollState())) {
            listOrder(todo.running) { todo.ticked(it) == it.steps.size }.forEach {
                val status = status(todo, it)
                ListRow(
                    it.label,
                    status,
                    detail = it.title,
                    highlight = status == RUNNING,
                    onOpen = { onOpen(it) },
                )
            }
        }
    }
}

/** The running test first, then unfinished ones, then finished ones. */
internal fun listOrder(
    running: Experiment?,
    isDone: (Experiment) -> Boolean,
): List<Experiment> = Experiment.entries.sortedWith(compareBy({ it != running }, isDone))

internal fun status(
    todo: TodoState,
    experiment: Experiment,
): String {
    val ticked = todo.ticked(experiment)
    return when {
        todo.running == experiment -> RUNNING
        ticked == experiment.steps.size -> "Done"
        else -> "$ticked of ${experiment.steps.size}"
    }
}

private const val RUNNING = "Running"
