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
        /** Frames in which the phone knew where the tapped spot was. */
        val markedFrames: Int,
        /** Longest time without a saved frame, from start to stop. */
        val longestGapS: Double,
        val saved: Boolean = true,
        /** Stop cleared the notes and temperatures. */
        val cleared: Boolean = true,
    ) : TestEvent

    /** The moment the dough was ready was saved. */
    data object ReadySaved : TestEvent

    /** Depth works again after the app was left and reopened. */
    data object CameraBack : TestEvent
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
 * Lets the phone tick a step by itself after [needed] passes. [judge] gets the number of passes so
 * far, and returns null for events that have nothing to do with the step.
 */
internal class Check(
    val needed: Int = 1,
    /** The scan type to use during the step; null if it doesn't matter. */
    val scanType: ScanType? = null,
    val judge: (event: TestEvent, passes: Int) -> Verdict?,
) {
    /** Whether [event] was meant for this step, good enough or not. */
    fun claims(event: TestEvent): Boolean = judge(event, 0) != null
}

/** Passes when [event] happens. */
internal fun on(
    event: TestEvent,
    scanType: ScanType? = null,
) = Check(scanType = scanType) { seen, _ -> if (seen == event) Verdict.Pass else null }

/**
 * Passes for a sound recording of at least [seconds]. It is meant for this step if it has this
 * [type] (null: any) and [notes] in its notes. [missing] names what the user should have entered,
 * given the passes so far, or returns null if it is complete.
 */
internal fun scan(
    seconds: Int,
    type: ScanType?,
    needed: Int = 1,
    notes: String = "",
    missing: (details: ScanDetails, passes: Int) -> String? = { _, _ -> null },
) = Check(needed, type) { event, passes ->
    val mine =
        event is TestEvent.Recorded &&
            (type == null || event.details.type == type) &&
            event.details.notes.contains(notes, ignoreCase = true)
    if (!mine) {
        null
    } else {
        val reason = flaw(event, seconds) ?: missing(event.details, passes)
        val typed = notes.isNotEmpty() || missing(ScanDetails(event.details.type), passes) != null
        when {
            reason == null -> Verdict.Pass
            typed && event.cleared -> Verdict.Fail("$reason. $RETYPE")
            else -> Verdict.Fail(reason)
        }
    }
}

/** Added for steps that need typing, or the next recording would fail too. */
internal const val RETYPE = "Stop cleared the notes and temperatures: type them again"

/** Good recordings of 2026-12-24 saved 5.6 to 8.9 depth images per second. */
private const val MIN_FRAMES_PER_S = 3

/** The longest gap in the recordings of 2026-12-24 was 2.6 s; this leaves about twice that. */
private const val MAX_GAP_S = 5.0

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
        scan.dropped * MAX_DROPPED > scan.frames -> "the phone couldn't save fast enough"
        scan.longestGapS > MAX_GAP_S -> "no depth for ${scan.longestGapS.toInt()} s; tracking may have been lost"
        scan.frames < scan.seconds * MIN_FRAMES_PER_S -> "too little depth; tracking may have been lost"
        else -> unmarked(scan)
    }

/** Half the frames is enough: the phone may lose the spot for a moment, or as you reach for Stop. */
private fun unmarked(scan: TestEvent.Recorded): String? {
    val target =
        when (scan.details.type) {
            // Nothing in it to mark, and shiny steel often has no depth.
            ScanType.EMPTY_BOWL -> return null

            ScanType.OTHER -> "object"

            else -> "dough"
        }
    return if (scan.markedFrames * 2 >= scan.frames) null else "the $target wasn't marked; tap it before recording"
}

/** The number of separate numbers in the notes, such as 3 in "20.1 x 14 x 6,5 cm". */
internal fun numbersIn(notes: String): Int = Regex("""\d+([.,]\d+)?""").findAll(notes).count()
