package io.github.aep9690.proofreader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Page.entries.forEach { Tab(it.label, selected = it == page, onClick = { onSelect(it) }) }
    }
}

@Composable
internal fun Tab(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .heightIn(min = 44.dp)
            .background(if (selected) Accent else Black)
            .border(1.dp, if (selected) Accent else Divider)
            .selectable(selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(text, style = TextStyle(color = if (selected) Black else White, fontSize = 14.sp), maxLines = 1)
    }
}
