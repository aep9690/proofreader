package io.github.aep9690.proofreader.ui

import io.github.aep9690.proofreader.recording.ScanDetails
import io.github.aep9690.proofreader.recording.ScanType

/** Something the app noticed that can complete a step of an [Experiment]. */
internal sealed interface TestEvent {
    /** A recording was saved. */
    data class Recorded(
        val details: ScanDetails,
        val seconds: Int,
        val frames: Int,
        val dropped: Int,
        val jumped: Boolean,
        /** The dough was still marked at the end. */
        val marked: Boolean,
        val saved: Boolean = true,
    ) : TestEvent

    /** The moment the dough was ready was saved. */
    data object ReadySaved : TestEvent

    /** Depth works again after the app was left and reopened. */
    data object CameraBack : TestEvent

    /** A recording cut short by the end of the app was found and kept. */
    data object Recovered : TestEvent
}

/** What an event means for a step. */
internal sealed interface Verdict {
    data object Pass : Verdict

    /** It was meant for the step but isn't good enough; [reason] tells the user what to change. */
    data class Fail(
        val reason: String,
    ) : Verdict
}

/**
 * Lets the phone tick a step by itself after [needed] passes. [judge] returns null for events that
 * have nothing to do with the step.
 */
internal class Check(
    val needed: Int = 1,
    val judge: (TestEvent) -> Verdict?,
)

/** Passes when [event] happens. */
internal fun on(event: TestEvent) = Check { if (it == event) Verdict.Pass else null }

/**
 * Passes for a sound recording of at least [seconds]. [mine] says whether a recording is meant for
 * this step; [missing] names what the user should have entered, or returns null if it is complete.
 */
internal fun scan(
    seconds: Int,
    needed: Int = 1,
    mine: (ScanDetails) -> Boolean = { true },
    missing: (ScanDetails) -> String? = { null },
) = Check(needed) { event ->
    if (event !is TestEvent.Recorded || !mine(event.details)) {
        null
    } else {
        (flaw(event, seconds) ?: missing(event.details))?.let { Verdict.Fail(it) } ?: Verdict.Pass
    }
}

/** Good recordings of 2026-12-24 saved 5.6 to 8.9 depth images per second. */
private const val MIN_FRAMES_PER_S = 3

/** More than 1 in this many frames lost means the phone couldn't keep up. */
private const val MAX_DROPPED = 20

private fun flaw(
    scan: TestEvent.Recorded,
    seconds: Int,
): String? =
    when {
        !scan.saved -> "it wasn't saved completely"
        scan.jumped -> "tracking jumped; move more slowly"
        scan.seconds < seconds -> "only ${scan.seconds} s; record at least $seconds s"
        scan.frames < scan.seconds * MIN_FRAMES_PER_S -> "too little depth; tracking may have been lost"
        scan.dropped * MAX_DROPPED > scan.frames -> "the phone couldn't save fast enough"
        !scan.marked -> "the dough wasn't marked; tap it before recording"
        else -> null
    }

internal fun ofType(type: ScanType): (ScanDetails) -> Boolean = { it.type == type }

internal fun notesSay(text: String): (ScanDetails) -> Boolean = { it.notes.contains(text, ignoreCase = true) }

/** The number of separate numbers in the notes, such as 3 in "20.1 x 14 x 6,5 cm". */
internal fun numbersIn(notes: String): Int = Regex("""\d+([.,]\d+)?""").findAll(notes).count()
