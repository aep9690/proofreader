package io.github.aep9690.proofreader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.aep9690.proofreader.BuildConfig
import io.github.aep9690.proofreader.recording.ReadyMark
import io.github.aep9690.proofreader.recording.ScanDetails
import io.github.aep9690.proofreader.recording.ScanInput
import io.github.aep9690.proofreader.recording.ScanType
import io.github.aep9690.proofreader.recording.Temperatures
import kotlinx.coroutines.delay
import java.time.Instant

/** What the user picks and types on the capture screen. */
internal class ScanForm {
    var scanType by mutableStateOf<ScanType?>(null)

    /** The experiment recordings belong to; set through [TodoState]. */
    var experiment by mutableStateOf<Experiment?>(null)

    /** Kept here because it must outlive the activity. */
    val turns = RecordingTurns()
    val recording: Boolean get() = turns.recording
    val notes = TextFieldState()
    val weight = TextFieldState()
    val ambientF = TextFieldState()
    val bowlF = TextFieldState()
    val doughF = TextFieldState()

    /** The details as typed now; the dough's don't apply to an empty bowl. */
    fun details(type: ScanType): ScanDetails {
        val dough = type != ScanType.EMPTY_BOWL
        return ScanDetails(
            type = type,
            notes = notes.text.toString(),
            doughWeightG = if (dough) weightG() else null,
            temperatures = temperatures().let { if (dough) it else it.copy(doughC = null) },
            experiment = experiment?.id,
        )
    }

    fun readyMark(at: Instant) =
        ReadyMark(
            appVersion = BuildConfig.VERSION_NAME,
            readyAt = at.toString(),
            notes = notes.text.toString(),
            doughWeightG = weightG(),
            temperatures = temperatures(),
            experiment = experiment?.id,
        )

    /** Whether every number typed can be saved. */
    val numbersValid: Boolean
        get() = isValidWeight(weight) && temperatureFields.all(::isValidTemperature)

    /** An invalid number would be left out of this recording and stay on screen for the next. */
    val canRecord: Boolean get() = scanType != null && numbersValid

    /**
     * Notes and temperatures belong to one moment; the scan type and weight usually carry over.
     * A temperature that couldn't be saved stays, so that it can be corrected.
     */
    fun clearMomentary() {
        notes.clearText()
        temperatureFields.filter(::isValidTemperature).forEach { it.clearText() }
    }

    /**
     * Clears notes and temperatures, and returns a function that puts them back. While the next
     * recording runs it does nothing, because they would be saved with that one. It returns false
     * if that loses something.
     */
    fun takeMomentary(): () -> Boolean {
        val before = (temperatureFields + notes).map { it to it.text.toString() }
        clearMomentary()
        val taken = before.filter { (field, text) -> text.isNotEmpty() && field.text.isEmpty() }
        return {
            // Anything typed since then stays.
            if (!recording) {
                taken.forEach { (field, text) -> if (field.text.isEmpty()) field.setTextAndPlaceCursorAtEnd(text) }
            }
            !recording || taken.isEmpty()
        }
    }

    private val temperatureFields get() = listOf(ambientF, bowlF, doughF)

    private fun weightG() = ScanInput.weightG(weight.text.toString())

    private fun temperatures() =
        Temperatures(
            ambientC = ScanInput.fahrenheitToC(ambientF.text.toString()),
            bowlC = ScanInput.fahrenheitToC(bowlF.text.toString()),
            doughC = ScanInput.fahrenheitToC(doughF.text.toString()),
        )
}

/** Says [what] went wrong and why. [lost]: the notes and temperatures couldn't be put back. */
internal fun saveProblem(
    what: String,
    cause: Throwable,
    lost: Boolean,
): String = "$what: ${cause.message}" + if (lost) ". Type the notes and temperatures again." else ""

internal fun isValidWeight(field: TextFieldState) =
    field.text.isEmpty() || ScanInput.weightG(field.text.toString()) != null

internal fun isValidTemperature(field: TextFieldState) =
    field.text.isEmpty() || ScanInput.fahrenheitToC(field.text.toString()) != null

/** Dough weight and the three temperatures, all optional. */
@Composable
internal fun Measurements(
    form: ScanForm,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        NumberField(form.weight, "Weight g", isValidWeight(form.weight), Modifier.weight(1f))
        val temperatures = listOf("Air °F" to form.ambientF, "Bowl °F" to form.bowlF, "Dough °F" to form.doughF)
        temperatures.forEach { (label, field) ->
            NumberField(field, label, isValidTemperature(field), Modifier.weight(1f))
        }
    }
}

/** Marks the moment the dough is ready. A stray touch doesn't count: it needs a second tap soon. */
@Composable
internal fun ReadyButton(
    enabled: Boolean,
    numbersValid: Boolean,
    onReady: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var asking by rememberAsking()
    PillButton(
        text =
            when {
                !numbersValid -> "Check numbers"
                asking -> "Tap again: ready"
                else -> "Dough is ready"
            },
        enabled = enabled && numbersValid,
        filled = asking,
        onClick = {
            if (asking) onReady()
            asking = !asking
        },
        modifier = modifier,
    )
}

/** For a button that needs a second tap: true after the first one, and false again a little later. */
@Composable
internal fun rememberAsking(): MutableState<Boolean> {
    val asking = remember { mutableStateOf(false) }
    LaunchedEffect(asking.value) {
        if (asking.value) {
            delay(CONFIRM_MS)
            asking.value = false
        }
    }
    return asking
}

private const val CONFIRM_MS = 4000L
