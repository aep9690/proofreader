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
            Experiment.entries.forEach {
                val status = status(todo, it)
                OpenRow(it.label, status, { onOpen(it) }, detail = it.title, highlight = status == RUNNING)
            }
        }
    }
}

internal fun status(
    todo: TodoState,
    experiment: Experiment,
): String {
    val ticked = todo.ticked(experiment)
    return when {
        ticked == experiment.steps.size -> "Done"
        todo.running == experiment -> RUNNING
        else -> "$ticked of ${experiment.steps.size}"
    }
}

private const val RUNNING = "Running"
