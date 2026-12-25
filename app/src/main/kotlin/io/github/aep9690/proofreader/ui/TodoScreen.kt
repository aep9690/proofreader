package io.github.aep9690.proofreader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** One subtab per [Experiment], its steps, and a button that starts it. */
@Composable
internal fun TodoScreen(
    todo: TodoState,
    onStart: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var shown by rememberSaveable { mutableStateOf(todo.running ?: Experiment.entries.first()) }
    Column(modifier.fillMaxSize()) {
        ExperimentTabs(shown, onSelect = { shown = it })
        // A new scroll position for each experiment.
        key(shown) { Instructions(todo, shown, Modifier.weight(1f)) }
        val running = todo.running == shown
        val enabled = running || todo.canChange
        Box(
            Modifier
                .padding(top = 12.dp)
                .fillMaxWidth()
                .height(60.dp)
                .background(if (enabled) Accent else Divider)
                .clickable(enabled, role = Role.Button) {
                    if (!running) todo.start(shown)
                    onStart()
                },
            contentAlignment = Alignment.Center,
        ) {
            BasicText(if (running) "Continue" else "Start", style = Style.button.copy(color = Black))
        }
    }
}

@Composable
private fun ExperimentTabs(
    shown: Experiment,
    onSelect: (Experiment) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Wraps, so that every test is in sight.
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Experiment.entries.forEach {
            val selected = it == shown
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .selectable(selected, role = Role.Tab, onClick = { onSelect(it) })
                    .drawBehind {
                        val y = size.height - 1.dp.toPx()
                        if (selected) drawLine(Accent, Offset(0f, y), Offset(size.width, y), 2.dp.toPx())
                    },
                contentAlignment = Alignment.Center,
            ) {
                BasicText(it.label, style = Style.body.copy(color = if (selected) White else Secondary), maxLines = 1)
            }
        }
    }
}

@Composable
private fun Instructions(
    todo: TodoState,
    experiment: Experiment,
    modifier: Modifier = Modifier,
) {
    val progress = todo.progress(experiment)
    val done = progress.zip(experiment.steps).count { (p, step) -> p.isTicked(step) }
    Column(modifier.verticalScroll(rememberScrollState())) {
        BasicText(experiment.title, Modifier.padding(top = 20.dp), style = Style.title)
        Section("Goal")
        BasicText(experiment.goal, style = Style.body)
        Section("Requirements")
        experiment.requirements.forEach { BasicText(it, Modifier.padding(bottom = 4.dp), style = Style.body) }
        Section("Instructions · $done of ${experiment.steps.size}")
        experiment.steps.zip(progress).forEachIndexed { i, (step, p) ->
            StepRow(i + 1, step, p, onToggle = { todo.toggle(experiment, i) })
        }
        if (progress.any { it != Progress() }) {
            BasicText(
                "Start over",
                Modifier
                    .clickable(role = Role.Button) { todo.clear(experiment) }
                    .padding(vertical = 16.dp),
                style = Style.body.copy(color = Accent),
            )
        }
    }
}

@Composable
private fun Section(
    title: String,
    modifier: Modifier = Modifier,
) {
    BasicText(title, modifier.padding(top = 20.dp, bottom = 6.dp), style = Style.section)
}

/** Tapping anywhere on the row ticks it, or starts the step over. */
@Composable
private fun StepRow(
    number: Int,
    step: Step,
    progress: Progress,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ticked = progress.isTicked(step)
    Row(
        modifier
            .fillMaxWidth()
            .toggleable(ticked, role = Role.Checkbox, onValueChange = { onToggle() })
            .drawBehind { drawLine(Divider, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }
            .padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .size(28.dp)
                .background(if (ticked) Accent else Black)
                .border(1.dp, if (ticked) Accent else Secondary),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(if (ticked) "✓" else "$number", style = Style.body.copy(color = if (ticked) Black else White))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BasicText(step.text, style = Style.body.copy(color = if (ticked) Secondary else White))
            progress.problem?.let { BasicText("Last one didn't count: $it", style = Style.small.copy(color = Accent)) }
            step.check?.let { BasicText(checkedBy(it, progress, ticked), style = Style.small) }
        }
    }
}

private fun checkedBy(
    check: Check,
    progress: Progress,
    ticked: Boolean,
): String =
    when {
        progress.byHand -> "Ticked by you"
        ticked -> "Checked by the phone"
        check.needed > 1 -> "The phone checks this · ${progress.passes} of ${check.needed}"
        else -> "The phone checks this"
    }

/** Shows on the scan page which experiment the recordings belong to. */
@Composable
internal fun RunningExperiment(
    todo: TodoState,
    onShow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val running = todo.running ?: return
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        BasicText(
            "${running.label}: see steps",
            Modifier
                .weight(1f)
                .clickable(role = Role.Button, onClick = onShow)
                .padding(vertical = 8.dp),
            style = Style.small.copy(color = Accent),
        )
        BasicText(
            "End test",
            Modifier
                .clickable(enabled = todo.canChange, role = Role.Button, onClick = todo::stop)
                .padding(vertical = 8.dp),
            style = Style.small.copy(color = if (todo.canChange) Secondary else Divider),
        )
    }
}
