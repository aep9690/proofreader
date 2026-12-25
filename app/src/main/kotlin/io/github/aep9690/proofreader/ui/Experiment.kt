package io.github.aep9690.proofreader.ui

import io.github.aep9690.proofreader.recording.ScanType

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
    val why: String,
    val need: String,
    val steps: List<String>,
    /** Selected when the experiment starts; null leaves the choice to the user. */
    val scanType: ScanType?,
) {
    PHONE_CHECK(
        id = "phone_check",
        label = "Phone check",
        title = "Check the app on this phone",
        why = "The newest features have only been tested on a computer. Do this first: the other tests rely on them.",
        need = "Any object on a table. About 5 minutes.",
        steps =
            listOf(
                "Tap the object on the camera image. The ring lands where you tapped, and stays on the object " +
                    "while you walk around it.",
                "Tap Hide depth, then Show depth. The ring doesn't move.",
                "The four number fields fit side by side, and you can read their labels. Tapping a label opens the " +
                    "keyboard.",
                "Record for 10 seconds and stop. The recording appears in the list.",
                "Tap Dough is ready twice. A ready entry appears in the list. Delete it again.",
                "Go to the home screen and come back. The camera image and the distance still work.",
                "Start another recording. After 10 seconds, force-stop the app (hold its icon, App info, " +
                    "Force stop). Open it again: the recording is in the list.",
            ),
        scanType = ScanType.OTHER,
    ),
    KNOWN_BOX(
        id = "known_box",
        label = "Known box",
        title = "Measure a box of known size",
        why =
            "Shows how far off the volumes are, and in which direction. Nothing has been checked against a " +
                "known volume yet.",
        need =
            "A closed box about 20 cm wide and 5 to 10 cm high, matte and printed all over, such as a cereal box " +
                "lying flat. A ruler.",
        steps =
            listOf(
                "Measure the box's length, width and height to the millimetre.",
                "Lay it on the bare counter, away from the wall, with 20 cm of clear counter all around.",
                "Tap Start, then tap the top of the box on the camera image.",
                "Type the three sizes in Notes.",
                "Record one slow circle, about 30 seconds, 25 to 40 cm away. Come down low on one stretch, so the " +
                    "camera sees the sides.",
                "Do it twice more, for three recordings. Type the sizes in Notes each time.",
            ),
        scanType = ScanType.OTHER,
    ),
    TURN_BOWL(
        id = "turn_bowl",
        label = "Turn the bowl",
        title = "Turn the bowl instead of walking around it",
        why = "If two half circles can be joined, you never have to reach behind the bowl again.",
        need = "Dough in its bowl, or something else that keeps its shape. A strip of patterned tape.",
        steps =
            listOf(
                "Stick the tape on the rim, on the side facing you.",
                "Tap Start, then tap the middle of the dough.",
                "Type \"side 1\" in Notes. Record a slow half circle around the side you can reach, about " +
                    "20 seconds.",
                "Turn the bowl half way round, so the tape is at the back. Don't record while it turns.",
                "Tap the dough again and type \"side 2\" in Notes. Record the same half circle.",
                "For comparison, pull the bowl away from the wall. Tap the dough, type \"full\" in Notes, and " +
                    "record a full circle.",
                "Do all of it within 5 minutes, before the dough has grown.",
            ),
        scanType = ScanType.OTHER,
    ),
    BOWL_SHAPE(
        id = "bowl_shape",
        label = "Bowl shape",
        title = "Measure your steel bowl",
        why =
            "The camera can't see the underside of the dough. The bowl's inside shape fills it in. In the glass " +
                "bowl, this gap added about 0.2 litres.",
        need = "Your usual steel bowl, empty and dry. A kitchen scale, water and a ruler.",
        steps =
            listOf(
                "Put the empty bowl on the bare counter. Tap Start, then tap the middle of the bowl.",
                "Record two slow circles. Steel is shiny, so this may work badly. That is worth knowing too.",
                "Put the bowl on the scale and set it to zero.",
                "Pour in 250 g of water. Stand the ruler upright in the middle and read the depth in millimetres.",
                "Repeat every 250 g up to 1 kg, then every 500 g until it is nearly full.",
                "Measure the inside width at the rim, and the height of the inside bottom above the counter.",
                "Send me the list of weights and depths, or type it in Notes and record a few seconds.",
            ),
        scanType = ScanType.EMPTY_BOWL,
    ),
    FULL_RISE(
        id = "full_rise",
        label = "Full rise",
        title = "Record a whole rise",
        why =
            "The first fair test of the forecast. Your own judgement of when the dough is ready is what the app " +
                "has to learn.",
        need = "Your usual dough and bowl. A kitchen scale and a food thermometer.",
        steps =
            listOf(
                "Weigh the dough and type the weight. It stays for the next scans.",
                "Take the dough's temperature in the middle, and the air's near the bowl. Type them with every scan.",
                "Type the recipe, with amounts, and the mixing time in the Notes of the first scan.",
                "Record two scans as soon as the dough is in the bowl, with type Start.",
                "Change the type to Rising. Record a scan every 15 minutes, always in the same place.",
                "Judge the dough as you normally would, for example with a poke. The moment you would call it done, " +
                    "tap Dough is ready twice.",
                "Record two last scans with type Done.",
                "Put the dough on the bare counter and record it once more, with type Other and \"on counter\" " +
                    "in Notes.",
                "After baking, tell me how it turned out: underproofed, right or overproofed.",
            ),
        scanType = ScanType.START,
    ),
}
