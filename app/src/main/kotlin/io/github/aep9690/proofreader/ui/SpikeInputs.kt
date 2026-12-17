package io.github.aep9690.proofreader.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aep9690.proofreader.ar.CaptureSettings
import io.github.aep9690.proofreader.recording.CameraInfo

// Spike-screen inputs: capture settings and recording notes.

/** Capture settings, one tap each; disabled while recording so a recording has one setting. */
@Composable
internal fun SettingsRow(
    settings: CaptureSettings,
    cameraConfigs: List<CameraInfo>,
    enabled: Boolean,
    onChange: (CaptureSettings) -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = settings
    val configs = cameraConfigs
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SettingChip(
                if (s.rawDepthOnly) "Depth: raw only" else "Depth: automatic",
                enabled,
                onClick = { onChange(s.copy(rawDepthOnly = !s.rawDepthOnly)) },
                modifier = Modifier.weight(1f),
            )
            SettingChip(
                if (s.fixedFocus) "Focus: fixed" else "Focus: auto",
                enabled,
                onClick = { onChange(s.copy(fixedFocus = !s.fixedFocus)) },
                modifier = Modifier.weight(1f),
            )
        }
        SettingChip(
            configs.getOrNull(s.cameraConfig)?.let { "Camera ${s.cameraConfig + 1}/${configs.size}: ${it.label}" }
                ?: "Camera: default",
            enabled && configs.size > 1,
            onClick = { onChange(s.copy(cameraConfig = (s.cameraConfig + 1) % configs.size)) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SettingChip(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .height(36.dp)
            .border(1.dp, Divider)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicText(text, style = TextStyle(color = if (enabled) White else Secondary, fontSize = 13.sp), maxLines = 1)
    }
}

/** Free-text notes saved in the recording's meta.json (as they are when Stop is tapped). */
@Composable
internal fun NotesField(
    notes: TextFieldState,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .fillMaxWidth()
            .border(1.dp, Divider)
            .padding(8.dp),
    ) {
        if (notes.text.isEmpty()) {
            BasicText(
                "Notes: object, distance, motion…",
                style = TextStyle(color = Secondary, fontSize = 14.sp),
            )
        }
        BasicTextField(
            state = notes,
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(color = White, fontSize = 14.sp),
            cursorBrush = SolidColor(Accent),
            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 3),
        )
    }
}
