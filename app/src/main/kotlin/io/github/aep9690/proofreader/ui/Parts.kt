package io.github.aep9690.proofreader.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** The design's header: an orange chevron and the title. All of it goes back. */
@Composable
internal fun BackHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clickable(role = Role.Button, onClick = onBack),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Level with the first line of a long title.
        Canvas(
            Modifier
                .padding(top = 6.dp)
                .size(14.dp, 22.dp)
                .semantics { contentDescription = "Back" },
        ) {
            val chevron =
                Path().apply {
                    moveTo(12.dp.toPx(), 2.dp.toPx())
                    lineTo(3.dp.toPx(), 11.dp.toPx())
                    lineTo(12.dp.toPx(), 20.dp.toPx())
                }
            drawPath(chevron, Accent, style = Stroke(3.dp.toPx()))
        }
        BasicText(title, Modifier.semantics { heading() }, style = Style.title)
    }
}

/** A row of a list. With [onOpen] it opens another screen, and has a chevron. */
@Composable
internal fun ListRow(
    title: String,
    status: String?,
    modifier: Modifier = Modifier,
    detail: String? = null,
    highlight: Boolean = false,
    onOpen: (() -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(if (onOpen == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onOpen))
            .drawBehind { drawLine(Divider, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }
            .padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(title, style = Style.body)
            detail?.let { BasicText(it, style = Style.small) }
        }
        status?.let {
            BasicText(it, style = Style.body.copy(color = if (highlight) Accent else Secondary), maxLines = 1)
        }
        if (onOpen != null) OpenChevron()
    }
}

@Composable
private fun OpenChevron(modifier: Modifier = Modifier) {
    Canvas(modifier.size(8.dp, 14.dp)) {
        val chevron =
            Path().apply {
                moveTo(1.dp.toPx(), 1.dp.toPx())
                lineTo(7.dp.toPx(), 7.dp.toPx())
                lineTo(1.dp.toPx(), 13.dp.toPx())
            }
        drawPath(chevron, Secondary, style = Stroke(2.dp.toPx()))
    }
}

/** The design's settings icon: two sliders. */
@Composable
internal fun SettingsButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .size(44.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Settings" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(24.dp)) {
            for ((x, y) in listOf(9.dp to 7.dp, 15.dp to 17.dp)) {
                val knob = Offset(x.toPx(), y.toPx())
                drawLine(White, Offset(4.dp.toPx(), knob.y), Offset(20.dp.toPx(), knob.y), 2.dp.toPx())
                drawCircle(Black, 3.dp.toPx(), knob)
                drawCircle(White, 3.dp.toPx(), knob, style = Stroke(2.dp.toPx()))
            }
        }
    }
}
