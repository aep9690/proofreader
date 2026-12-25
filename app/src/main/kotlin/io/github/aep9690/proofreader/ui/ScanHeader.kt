package io.github.aep9690.proofreader.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.aep9690.proofreader.CoreStatus

/** The app's name and the way to the settings, and an error if measuring can't work. */
@Composable
internal fun ScanHeader(
    core: CoreStatus,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText("Proofreader", Modifier.weight(1f), style = Style.title)
            SettingsButton(onSettings)
        }
        if (core is CoreStatus.Failed) {
            BasicText(
                "Can't measure: the measurement core didn't load. ${core.message}",
                style = Style.body.copy(color = Accent),
            )
        }
    }
}
