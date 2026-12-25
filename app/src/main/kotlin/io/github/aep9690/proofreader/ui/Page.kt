package io.github.aep9690.proofreader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** The app's two pages. */
internal enum class Page(
    val label: String,
) {
    SCAN("Scan"),
    TODO("To do"),
}

/** Switches between [Page]s. */
@Composable
internal fun PageTabs(
    page: Page,
    onSelect: (Page) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Page.entries.forEach {
            val selected = it == page
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .background(if (selected) Accent else Black)
                    .border(1.dp, if (selected) Accent else Divider)
                    .selectable(selected, role = Role.Tab, onClick = { onSelect(it) }),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(it.label, style = Style.body.copy(color = if (selected) Black else White), maxLines = 1)
            }
        }
    }
}
