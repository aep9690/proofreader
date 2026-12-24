package io.github.aep9690.proofreader.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
                "Notes: e.g. empty bowl, start of rise, dough weight…",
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
