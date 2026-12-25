package io.github.aep9690.proofreader.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.aep9690.proofreader.BuildConfig
import io.github.aep9690.proofreader.CoreStatus

@Composable
internal fun SettingsScreen(
    todo: TodoState,
    core: CoreStatus,
    onBack: () -> Unit,
    onTodo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Cover("Settings", onBack, modifier) {
        val done = Experiment.entries.count { todo.ticked(it) == it.steps.size }
        ListRow("To do", "$done of ${Experiment.entries.size} done", Modifier.padding(top = 12.dp), onOpen = onTodo)
        val app = "app ${BuildConfig.VERSION_NAME}"
        when (core) {
            CoreStatus.Loading -> ListRow("Version", "core loading… · $app")
            is CoreStatus.Ready -> ListRow("Version", "core ${core.version} · $app")
            is CoreStatus.Failed -> ListRow("Version", app, detail = "Core failed: ${core.message}")
        }
    }
}
