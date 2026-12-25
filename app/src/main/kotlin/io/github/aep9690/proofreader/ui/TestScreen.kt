package io.github.aep9690.proofreader.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

/** One test: what it is for, what it needs, its steps, and a button that starts it. */
@Composable
internal fun TestScreen(
    todo: TodoState,
    experiment: Experiment,
    onBack: () -> Unit,
    onStart: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Cover(experiment.title, onBack, modifier) {
        Instructions(todo, experiment, Modifier.weight(1f))
        val running = todo.running == experiment
        val enabled = running || todo.canChange
        Box(
            Modifier
                .padding(top = 12.dp)
                .fillMaxWidth()
                .height(60.dp)
                .background(if (enabled) Accent else Divider)
                .clickable(enabled, role = Role.Button) {
                    todo.start(experiment)
                    onStart()
                },
            contentAlignment = Alignment.Center,
        ) {
            BasicText(if (running) "Continue" else "Start", style = Style.button.copy(color = Black))
        }
    }
}

@Composable
private fun Instructions(
    todo: TodoState,
    experiment: Experiment,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    Column(modifier.verticalScroll(scroll)) {
        Section("Goal")
        BasicText(experiment.goal, style = Style.body)
        Section("Requirements")
        experiment.requirements.forEach { BasicText(it, Modifier.padding(bottom = 4.dp), style = Style.body) }
        Section("Instructions · ${todo.ticked(experiment)} of ${experiment.steps.size}")
        // Kept when Android recreates the activity, but not when the screen is left.
        var scrolled by rememberSaveable { mutableStateOf(false) }
        // Not before the ticks are known: they decide where to scroll.
        if (todo.loaded) {
            Steps(todo, experiment, scroll, scrolled, onScroll = { scrolled = true })
        } else {
            // In a new process: without the steps, the page was too short to keep its position.
            SideEffect { scrolled = false }
        }
    }
}

/** The steps. Unless already [scrolled], [scroll] jumps to the current one, and then leaves the user in peace. */
@Composable
private fun Steps(
    todo: TodoState,
    experiment: Experiment,
    scroll: ScrollState,
    scrolled: Boolean,
    onScroll: () -> Unit,
) {
    val progress = todo.progress(experiment)
    val unmatched = todo.unmatched == experiment
    val current = currentStep(experiment.steps, progress) ?: 0.takeIf { unmatched }
    val tops = remember { mutableStateMapOf<Int, Int>() }
    val done by rememberUpdatedState(onScroll)
    LaunchedEffect(Unit) {
        // The position is known only after the first layout.
        if (current != null && !scrolled) scroll.scrollTo(snapshotFlow { tops[current] }.filterNotNull().first())
        done()
    }
    experiment.steps.zip(progress).forEachIndexed { i, (step, p) ->
        Column(Modifier.onPlaced { tops[i] = it.positionInParent().y.roundToInt() }) {
            // With the current step, so that it is in sight.
            if (unmatched && i == current) {
                BasicText(
                    "Last recording matched no step: check the scan type and notes",
                    Modifier.padding(top = 14.dp),
                    style = Style.small.copy(color = Accent),
                )
            }
            StepRow(i + 1, step, p, onToggle = { todo.toggle(experiment, i) })
        }
    }
    if (progress.any { it != Progress() }) StartOver(onConfirm = { todo.clear(experiment) })
}

/** Forgets every tick, so a stray touch doesn't count: it needs a second tap soon. */
@Composable
private fun StartOver(
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var asking by rememberAsking()
    BasicText(
        if (asking) "Tap again to start over" else "Start over",
        modifier
            .clickable(role = Role.Button) {
                if (asking) onConfirm()
                asking = !asking
            }.padding(vertical = 16.dp),
        style = Style.body.copy(color = Accent),
    )
}

@Composable
private fun Section(
    title: String,
    modifier: Modifier = Modifier,
) {
    BasicText(title, modifier.padding(top = 28.dp, bottom = 8.dp), style = Style.section)
}

/** Tapping anywhere on the row ticks or unticks it. */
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

internal fun checkedBy(
    check: Check,
    progress: Progress,
    ticked: Boolean,
): String =
    when {
        progress.byHand -> "Ticked by you · phone counted ${progress.passes} of ${check.needed}"
        ticked -> "Checked by the phone"
        check.needed > 1 -> "The phone checks this · ${progress.passes} of ${check.needed}"
        else -> "The phone checks this"
    }

/** Shows on the scan page which experiment the recordings belong to. */
@Composable
internal fun RunningExperiment(
    todo: TodoState,
    onShow: (Experiment) -> Unit,
    modifier: Modifier = Modifier,
) {
    val running = todo.running ?: return
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        BasicText(
            "${running.label}: see steps",
            Modifier
                .weight(1f)
                .clickable(role = Role.Button, onClick = { onShow(running) })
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
