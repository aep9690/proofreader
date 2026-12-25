package io.github.aep9690.proofreader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One subtab per [Experiment], its steps, and a button that starts it. */
@Composable
internal fun TodoScreen(
    todo: TodoState,
    onStart: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var shown by rememberSaveable { mutableStateOf(todo.running ?: Experiment.entries.first()) }
    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Experiment.entries.forEach {
                Tab(if (todo.isDone(it)) "✓ ${it.label}" else it.label, it == shown, onClick = { shown = it })
            }
        }
        // A new scroll position for each experiment.
        key(shown) { Instructions(todo, shown, Modifier.weight(1f)) }
        PillButton(
            text = if (todo.running == shown) "Continue" else "Start",
            enabled = todo.canChange || todo.running == shown,
            filled = true,
            onClick = {
                if (todo.running != shown) todo.start(shown)
                onStart()
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun Instructions(
    todo: TodoState,
    experiment: Experiment,
    modifier: Modifier = Modifier,
) {
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BasicText(experiment.title, style = TextStyle(color = White, fontSize = 22.sp))
        Labelled("Why", experiment.why)
        Labelled("You need", experiment.need)
        BasicText("Steps", style = LABEL)
        experiment.steps.forEachIndexed { i, text ->
            Step(i + 1, text, todo.isTicked(experiment, i), onTick = { todo.tick(experiment, i) })
        }
        if (experiment.steps.indices.any { todo.isTicked(experiment, it) }) {
            BasicText(
                "Clear the ticks to do it again",
                Modifier
                    .clickable(role = Role.Button) { todo.clear(experiment) }
                    .padding(vertical = 12.dp),
                style = TextStyle(color = Secondary, fontSize = 14.sp),
            )
        }
    }
}

@Composable
private fun Labelled(
    label: String,
    text: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        BasicText(label, style = LABEL)
        BasicText(text, style = BODY)
    }
}

@Composable
private fun Step(
    number: Int,
    text: String,
    ticked: Boolean,
    onTick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .toggleable(ticked, role = Role.Checkbox, onValueChange = { onTick() })
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(28.dp)
                .background(if (ticked) Accent else Black)
                .border(1.dp, if (ticked) Accent else Secondary),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                if (ticked) "✓" else "$number",
                style = TextStyle(color = if (ticked) Black else White, fontSize = 14.sp),
            )
        }
        BasicText(text, Modifier.weight(1f), style = if (ticked) BODY.copy(color = Secondary) else BODY)
    }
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
            style = TextStyle(color = Accent, fontSize = 14.sp),
        )
        BasicText(
            "End test",
            Modifier
                .clickable(enabled = todo.canChange, role = Role.Button, onClick = todo::stop)
                .padding(vertical = 8.dp),
            style = TextStyle(color = if (todo.canChange) Secondary else Divider, fontSize = 14.sp),
        )
    }
}

private val LABEL = TextStyle(color = Accent, fontSize = 12.sp)
private val BODY = TextStyle(color = White, fontSize = 16.sp, lineHeight = 22.sp)
