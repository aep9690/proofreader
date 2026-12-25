package io.github.aep9690.proofreader.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun SettingsScreen(
    todo: TodoState,
    onBack: () -> Unit,
    onTodo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Cover("Settings", onBack, modifier) {
        val done = Experiment.entries.count { todo.ticked(it) == it.steps.size }
        OpenRow("To do", "$done of ${Experiment.entries.size} done", onTodo, Modifier.padding(top = 12.dp))
    }
}
