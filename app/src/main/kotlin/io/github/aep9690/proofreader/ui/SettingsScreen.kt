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
        val coreVersion =
            when (core) {
                CoreStatus.Loading -> "core loading…"
                is CoreStatus.Ready -> "core ${core.version}"
                is CoreStatus.Failed -> "core failed: ${core.message}"
            }
        // As detail, because that wraps when the font is large.
        ListRow("Version", status = null, detail = "app ${BuildConfig.VERSION_NAME} · $coreVersion")
    }
}
