package io.github.aep9690.proofreader.ui

import io.github.aep9690.proofreader.recording.ScanDetails
import io.github.aep9690.proofreader.recording.ScanType

/** One thing to do. With a [check], the phone ticks it; the user can always tick it too. */
internal class Step(
    val text: String,
    val check: Check? = null,
)

/**
 * A test for the user to run, shown on the To do tab.
 *
 * [id] is stored in recordings and with the ticked steps; don't change it. Add new steps at the
 * end, because ticks are remembered by position.
 */
internal enum class Experiment(
    val id: String,
    val label: String,
    val title: String,
    val goal: String,
    val requirements: List<String>,
    val steps: List<Step>,
    /** Selected when the experiment starts; null leaves the choice to the user. */
    val scanType: ScanType?,
) {
    PHONE_CHECK(
        id = "phone_check",
        label = "Phone check",
        title = "Check the app on this phone",
        goal = "Make sure the newest features work, because the other tests rely on them.",
        requirements = listOf("Any object on a table", "5 minutes"),
        steps =
            listOf(
                Step(
                    "Tap the object on the camera image. The ring lands where you tapped, and stays on the object " +
                        "while you walk around it.",
                ),
                Step("Tap Hide depth, then Show depth. The ring doesn't move."),
                Step(
                    "The four number fields fit side by side, and you can read their labels. Tapping a label opens " +
                        "the keyboard.",
                ),
                Step("Tap the object, then record for 10 seconds and stop.", scan(seconds = 8)),
                Step("Tap Dough is ready twice.", on(TestEvent.ReadySaved)),
                Step("Go to the home screen, then come back to the app.", on(TestEvent.CameraBack)),
                Step(
                    "Start another recording. After 10 seconds, force-stop the app: hold its icon, App info, " +
                        "Force stop. Then open it again.",
                    on(TestEvent.Recovered),
                ),
                Step("Delete these test recordings from the list on the Scan page."),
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
                Step("Measure the box's length, width and height to the millimetre."),
                Step("Lay it on the bare counter, away from the wall."),
                Step(
                    "Tap the top of the box and type its three sizes in Notes. Record one slow circle from 25 to " +
                        "40 cm away. Come down low on one stretch, so the camera sees the sides. Do this 3 times.",
                    scan(
                        seconds = 25,
                        needed = 3,
                        missing = { if (numbersIn(it.notes) < BOX_SIZES) "type all three sizes in Notes" else null },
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
                    "Put the empty bowl on the bare counter and tap its middle. Record 2 slow circles. Shiny steel " +
                        "may not scan well, and that is worth knowing too.",
                    scan(seconds = 25, needed = 2, mine = ofType(ScanType.EMPTY_BOWL)),
                ),
                Step("Put the bowl on the scale and set it to zero."),
                Step(
                    "Pour in 250 g of water. Stand the ruler upright in the middle and note the depth in " +
                        "millimetres.",
                ),
                Step("Repeat every 250 g up to 1 kg, then every 500 g until it is nearly full."),
                Step("Measure the inside width at the rim, and the height of the inside bottom above the counter."),
                Step("Send Claude the list of weights and depths."),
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
                Step("Stick the tape on the rim, on the side facing you."),
                Step(
                    "Tap the dough and type \"side 1\" in Notes. Record a slow half circle around the " +
                        "side you can reach.",
                    scan(seconds = 12, mine = notesSay("side 1")),
                ),
                Step("Turn the bowl half way round, so the tape is at the back. Don't record while it turns."),
                Step(
                    "Tap the dough again and type \"side 2\" in Notes. Record the same half circle.",
                    scan(seconds = 12, mine = notesSay("side 2")),
                ),
                Step(
                    "Pull the bowl away from the wall. Tap the dough, type \"full\" in Notes and record a full circle.",
                    scan(seconds = 25, mine = notesSay("full")),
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
                Step("Weigh the dough. Take the temperature of its middle, and of the air near the bowl."),
                Step(
                    "Type the weight and temperatures, and the recipe and mixing time in Notes. Tap the dough and " +
                        "record 2 scans with type Start.",
                    scan(seconds = 25, needed = 2, mine = ofType(ScanType.START), missing = ::missingAtStart),
                ),
                Step(
                    "Change the type to Rising. Record a scan every 15 minutes, in the same place, with both " +
                        "temperatures. At least 3.",
                    scan(seconds = 25, needed = 3, mine = ofType(ScanType.RISING), missing = ::missingTemperature),
                ),
                Step(
                    "Judge the dough as you normally would. The moment you would call it done, tap " +
                        "Dough is ready twice.",
                    on(TestEvent.ReadySaved),
                ),
                Step(
                    "Record 2 last scans with type Done.",
                    scan(seconds = 25, needed = 2, mine = ofType(ScanType.DONE)),
                ),
                Step(
                    "Put the dough on the bare counter. Record it with type Other and \"on counter\" in Notes.",
                    scan(seconds = 25, mine = { it.type == ScanType.OTHER && notesSay("counter")(it) }),
                ),
                Step("After baking, tell Claude how it turned out: under, right or over."),
            ),
        scanType = ScanType.START,
    ),
}

private const val BOX_SIZES = 3

private fun missingAtStart(details: ScanDetails): String? =
    if (details.doughWeightG == null) "type the dough's weight" else missingTemperature(details)

private fun missingTemperature(details: ScanDetails): String? =
    when {
        details.temperatures.doughC == null -> "type the dough's temperature"
        details.temperatures.ambientC == null -> "type the air's temperature"
        else -> null
    }
