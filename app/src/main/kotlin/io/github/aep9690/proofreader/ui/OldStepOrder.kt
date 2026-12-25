package io.github.aep9690.proofreader.ui

/**
 * The steps in the order of the first released To do list, which saved ticks by position. Don't
 * change it. "delete" and "send_list" are gone: the steps in their place cover more, so an old tick
 * doesn't count for them. "rim_width" was one step with the bottom's height, which is new and open.
 */
internal val Experiment.oldStepOrder: List<String>
    get() =
        when (this) {
            Experiment.PHONE_CHECK -> listOf("ring", "hide_depth", "fields", "record", "ready", "leave", "delete")
            Experiment.KNOWN_BOX -> listOf("measure", "lay", "record")
            Experiment.BOWL_SHAPE -> listOf("scan", "scale", "first_water", "more_water", "rim_width", "send_list")
            Experiment.TURN_BOWL -> listOf("tape", "side_1", "turn", "side_2", "full")
            Experiment.FULL_RISE -> listOf("weigh", "start", "rising", "ready", "done", "counter", "outcome")
        }
