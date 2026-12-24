package io.github.aep9690.proofreader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aep9690.proofreader.recording.ScanType

/** One button per [ScanType]; the chosen one is filled. */
@Composable
internal fun ScanTypeRow(
    selected: ScanType?,
    onSelect: (ScanType) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ScanType.entries.forEach { type ->
            val on = type == selected
            Box(
                Modifier
                    .weight(if (type == ScanType.EMPTY_BOWL) WIDE_CHIP else 1f)
                    .height(40.dp)
                    .background(if (on) Accent else Black)
                    .border(1.dp, if (on) Accent else Divider)
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(type) }),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    type.label,
                    style = TextStyle(color = if (on) Black else White, fontSize = 13.sp),
                    maxLines = 1,
                )
            }
        }
    }
}

/** Room for the longest label. */
private const val WIDE_CHIP = 1.6f

/** A short number field with its [label] always in view; its border turns orange while [valid] is false. */
@Composable
internal fun NumberField(
    state: TextFieldState,
    label: String,
    valid: Boolean,
    modifier: Modifier = Modifier,
) {
    BasicTextField(
        state = state,
        modifier = modifier,
        textStyle = TextStyle(color = White, fontSize = 14.sp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        cursorBrush = SolidColor(Accent),
        lineLimits = TextFieldLineLimits.SingleLine,
        // The label and border are part of the field, so tapping them starts typing too.
        decorator = { text ->
            Column(
                Modifier
                    .border(1.dp, if (valid) Divider else Accent)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
            ) {
                BasicText(label, style = TextStyle(color = Secondary, fontSize = 11.sp), maxLines = 1)
                Box(Modifier.fillMaxWidth()) { text() }
            }
        },
    )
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
                "Notes (optional)",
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
