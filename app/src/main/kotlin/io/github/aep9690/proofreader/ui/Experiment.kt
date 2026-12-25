package io.github.aep9690.proofreader.ui

import io.github.aep9690.proofreader.recording.ScanDetails
import io.github.aep9690.proofreader.recording.ScanType

/**
 * One thing to do. With a [check], the phone ticks it; the user can always tick it too. Ticks are
 * saved with the [id], so steps can move. A step that now asks for more needs a new id.
 */
internal class Step(
    val id: String,
    val text: String,
    val check: Check? = null,
)

/**
 * A test for the user to run, listed on the To do screen.
 *
 * [id] is stored in recordings and with the ticked steps; don't change it.
 */
internal enum class Experiment(
    val id: String,
    val label: String,
    val title: String,
    val goal: String,
    val requirements: List<String>,
    val steps: List<Step>,
    /** Selected at the start, unless the next step's check asks for another. */
    val scanType: ScanType,
) {
    PHONE_CHECK(
        id = "phone_check",
        label = "Phone check",
        title = "Check the app on this phone",
        goal = "Make sure the newest features work, because the other tests rely on them.",
        requirements =
            listOf(
                "Any object on a table",
                "15 minutes",
                "Android's Developer options: in Settings > About phone, tap Build number 7 times",
            ),
        steps =
            listOf(
                Step(
                    "ring",
                    "Tap the object on the camera image. The ring lands where you tapped, and stays on the object " +
                        "while you walk around it.",
                ),
                Step("hide_depth", "Tap Hide depth, then Show depth. The ring doesn't move."),
                Step(
                    "fields",
                    "The four number fields fit side by side, and you can read their labels. Tapping a label opens " +
                        "the keyboard.",
                ),
                Step(
                    "record",
                    "Tap the object. Record for 10 seconds while you move slowly around it, then stop.",
                    scan(seconds = 8, type = null),
                ),
                Step(
                    "sideways",
                    "Tap the object and start a recording. Turn the phone sideways. The screen stays upright, and " +
                        "the ring stays on the object.",
                ),
                Step(
                    "dark_mode",
                    "Still recording, switch dark mode in Quick Settings. The recording goes on. Then stop it.",
                ),
                Step(
                    "quick_restart",
                    "Tap Record, Stop and Record quickly. Wait 5 seconds, then stop. The list shows two new " +
                        "recordings.",
                ),
                Step("ready", "Tap Dough is ready twice.", on(TestEvent.ReadySaved)),
                Step("leave", "Go to the home screen, then come back to the app.", on(TestEvent.CameraBack)),
                Step(
                    "not_kept",
                    "In Settings > System > Developer options, turn on \"Don't keep activities\". Leave the app and " +
                        "come back 3 times. The camera comes back each time.",
                ),
                Step(
                    "not_kept_recording",
                    "Start a recording, leave the app and come back. Leaving ends the recording: it is in the list, " +
                        "and the camera comes back.",
                ),
                Step("keep_again", "Turn \"Don't keep activities\" off again."),
                Step("delete_recordings", "Delete these test recordings from the list on the Scan page."),
            ),
        scanType = ScanType.OTHER,
    ),
    KNOWN_BOX(
        id = "known_box",
        label = "Known box",
        title = "Measure a box of known size",
        goal = "Find out how far off the volumes are, and in which direction.",
        requirements =
            listOf(
                "A closed, matte box with print all over, about 20 cm wide and 5 to 10 cm high",
                "A ruler",
                "20 cm of clear counter on every side",
            ),
        steps =
            listOf(
                Step("measure", "Measure the box's length, width and height to the millimetre."),
                Step("lay", "Lay it on the bare counter, away from the wall."),
                Step(
                    "record",
                    "Tap the top of the box and type its three sizes in Notes. Record a slow 30-second circle from " +
                        "25 to 40 cm away, coming down low on one stretch so the camera sees the sides. Do all of " +
                        "this 3 times, because Stop clears the mark and the notes.",
                    scan(
                        seconds = 25,
                        type = ScanType.OTHER,
                        needed = 3,
                        missing = { details, _ ->
                            if (numbersIn(details.notes) < BOX_SIZES) "type all three sizes in Notes" else null
                        },
                    ),
                ),
            ),
        scanType = ScanType.OTHER,
    ),
    BOWL_SHAPE(
        id = "bowl_shape",
        label = "Bowl shape",
        title = "Measure your steel bowl",
        goal = "Learn the bowl's inside shape, to fill in the underside of the dough that the camera can't see.",
        requirements = listOf("Your usual steel bowl, empty and dry", "A kitchen scale", "Water", "A ruler"),
        steps =
            listOf(
                Step(
                    "scan",
                    "Put the empty bowl on the bare counter. Make 2 recordings, each one slow circle of about 30 " +
                        "seconds. Shiny steel may not scan well, and that is worth knowing too.",
                    scan(seconds = 25, type = ScanType.EMPTY_BOWL, needed = 2),
                ),
                Step(
                    "ruler",
                    "Look where the 0 of your ruler is. If it's at the very end, note 0. If not, put the ruler's end " +
                        "at the edge of a sheet of paper and mark where the 0 is. Measure from the edge to the mark, " +
                        "starting at the 0, and note that. Always note plain readings and never add this yourself. " +
                        "Measured before? Plain depths are fine, but redo the width if you didn't start at the 0.",
                ),
                Step("scale", "Put the bowl on the scale and set it to zero."),
                Step(
                    "first_water",
                    "Pour in 250 g of water. Note the weight while nothing touches the bowl. Then stand the ruler " +
                        "upright in the middle, note the depth in millimetres, and take the ruler out.",
                ),
                Step(
                    "more_water",
                    "Repeat this every 250 g up to 1 kg, then every 500 g until it is nearly full. Don't set the " +
                        "scale to zero in between: each weight is all the water so far. If the scale switches off, " +
                        "add the last weight you noted to every later one.",
                ),
                Step(
                    "rim_width",
                    "Empty the bowl. Lay the ruler straight across the rim, with its 0 mark at the inside edge. Note " +
                        "the width up to the inside edge on the other side.",
                ),
                Step(
                    "inside_depth",
                    "Lay something straight across the rim, sticking out past it on one side. Stand the ruler on the " +
                        "middle of the inside bottom, and note the reading at the lower edge of the straight thing. " +
                        "Leave it there for the next step.",
                ),
                Step(
                    "bottom_height",
                    "With the bowl on the counter, stand the same end of the ruler on the counter beside it and note " +
                        "the reading at that same edge. Claude subtracts the inside depth to get the height of the " +
                        "bottom; the missing part cancels out. Take care with both: 1 mm off shifts every volume by " +
                        "25 to 40 mL.",
                ),
                Step(
                    "send_numbers",
                    "Send Claude all the readings: every water weight with its depth, the width at the rim, the " +
                        "inside depth, the rim's height above the counter, and the size of the ruler's missing part.",
                ),
            ),
        scanType = ScanType.EMPTY_BOWL,
    ),
    TURN_BOWL(
        id = "turn_bowl",
        label = "Turn the bowl",
        title = "Turn the bowl instead of walking around it",
        goal = "Find out whether two half circles can be joined, so you never have to reach behind the bowl.",
        requirements =
            listOf(
                "Dough in its bowl, or something else that keeps its shape",
                "A strip of patterned tape",
                "5 minutes without a break, so the dough doesn't grow in between",
            ),
        steps =
            listOf(
                Step("tape", "Stick the tape on the rim, on the side facing you."),
                Step(
                    "side_1",
                    "Tap the dough and type \"side 1\" in Notes. Record a slow half circle of about 15 seconds " +
                        "around the side you can reach.",
                    scan(seconds = 12, type = ScanType.OTHER, notes = "side 1"),
                ),
                Step("turn", "Turn the bowl half way round, so the tape is at the back. Don't record while it turns."),
                Step(
                    "side_2",
                    "Tap the dough again and type \"side 2\" in Notes. Record the same half circle.",
                    scan(seconds = 12, type = ScanType.OTHER, notes = "side 2"),
                ),
                Step(
                    "full",
                    "Pull the bowl away from the wall. Tap the dough again, type \"full\" in Notes and record a " +
                        "full circle of about 30 seconds.",
                    scan(seconds = 25, type = ScanType.OTHER, notes = "full"),
                ),
            ),
        scanType = ScanType.OTHER,
    ),
    FULL_RISE(
        id = "full_rise",
        label = "Full rise",
        title = "Record a whole rise",
        goal = "Test the forecast fairly, and teach the app when you call dough ready.",
        requirements = listOf("Your usual dough and bowl", "A kitchen scale", "A food thermometer"),
        steps =
            listOf(
                Step("weigh", "Weigh the dough. Take the temperature of its middle, and of the air near the bowl."),
                Step(
                    "start",
                    "Type the weight, both temperatures, and in Notes the recipe and mixing time. Tap the dough and " +
                        "record a slow 30-second circle with type Start. Then tap it again and record another.",
                    scan(
                        seconds = 25,
                        type = ScanType.START,
                        needed = 2,
                        missing = { details, passes -> if (passes == 0) missingAtStart(details) else null },
                    ),
                ),
                Step(
                    "rising",
                    "Change the type to Rising. Every 15 minutes, tap the dough, type both temperatures and record " +
                        "the same circle from the same place. At least 3 times.",
                    scan(
                        seconds = 25,
                        type = ScanType.RISING,
                        needed = 3,
                        missing = { details, _ -> missingTemperature(details) },
                    ),
                ),
                Step(
                    "ready",
                    "Judge the dough as you normally would. The moment you would call it done, tap " +
                        "Dough is ready twice.",
                    on(TestEvent.ReadySaved, ScanType.RISING), // until then, more scans are still of the rise
                ),
                Step(
                    "done",
                    "Change the type to Done and record the same circle twice. Tap the dough before each.",
                    scan(seconds = 25, type = ScanType.DONE, needed = 2),
                ),
                Step(
                    "counter",
                    "Put the dough on the bare counter. Change the type to Other, tap the dough, type \"on counter\" " +
                        "in Notes and record the same circle.",
                    scan(seconds = 25, type = ScanType.OTHER, notes = "counter"),
                ),
                Step("outcome", "After baking, tell Claude how it turned out: under, right or over."),
            ),
        scanType = ScanType.START,
    ),
}

private const val BOX_SIZES = 3

internal fun missingAtStart(details: ScanDetails): String? =
    if (details.doughWeightG == null) "type the dough's weight" else missingTemperature(details)

internal fun missingTemperature(details: ScanDetails): String? =
    when {
        details.temperatures.doughC == null -> "type the dough's temperature"
        details.temperatures.ambientC == null -> "type the air's temperature"
        else -> null
    }
