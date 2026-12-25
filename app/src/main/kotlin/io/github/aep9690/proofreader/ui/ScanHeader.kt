package io.github.aep9690.proofreader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aep9690.proofreader.BuildConfig
import io.github.aep9690.proofreader.CoreStatus

/** The app's name and versions, and the way to the settings. */
@Composable
internal fun ScanHeader(
    core: CoreStatus,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BasicText("Proofreader", Modifier.alignByBaseline(), style = Style.title.copy(fontSize = 24.sp))
            BasicText(coreLabel(core), Modifier.alignByBaseline(), style = Style.small)
        }
        SettingsButton(onSettings)
    }
}

private fun coreLabel(core: CoreStatus): String =
    when (core) {
        CoreStatus.Loading -> "core loading…"
        is CoreStatus.Ready -> "core ${core.version} · app ${BuildConfig.VERSION_NAME}"
        is CoreStatus.Failed -> "core failed: ${core.message}"
    }
