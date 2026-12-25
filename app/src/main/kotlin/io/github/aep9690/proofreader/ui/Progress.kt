package io.github.aep9690.proofreader.ui

/** How far a step is. */
internal data class Progress(
    /** Passes the phone counted. */
    val passes: Int = 0,
    /** Ticked by the user. */
    val byHand: Boolean = false,
    /** Why the phone didn't accept the last attempt. */
    val problem: String? = null,
) {
    fun isTicked(step: Step): Boolean = byHand || (step.check != null && passes >= step.check.needed)

    /** The user's tap: ticks the step whatever the phone found, takes that back, or starts the step over. */
    fun toggled(step: Step): Progress =
        when {
            byHand -> copy(byHand = false)
            isTicked(step) -> Progress()
            else -> copy(byHand = true, problem = null)
        }

    /** The phone keeps counting under a tick by hand. */
    fun after(
        event: TestEvent,
        step: Step,
    ): Progress {
        val check = step.check?.takeIf { passes < it.needed }
        return when (val verdict = check?.judge(event, passes)) {
            null -> this
            Verdict.Pass -> copy(passes = passes + 1, problem = null)
            is Verdict.Fail -> if (byHand) this else copy(problem = verdict.reason)
        }
    }

    companion object {
        /** For example "0,2,1h": nothing yet, 2 passes, 1 pass and ticked by hand. */
        fun save(steps: List<Progress>): String =
            steps.joinToString(",") { "${it.passes}${if (it.byHand) BY_HAND else ""}" }

        /** Reads what [save] wrote; anything else counts as not done. Always returns [count] steps. */
        fun load(
            text: String?,
            count: Int,
        ): List<Progress> {
            val parts = text.orEmpty().split(',')
            return List(count) {
                val part = parts.getOrElse(it) { "" }
                Progress(
                    passes = part.removeSuffix(BY_HAND).toIntOrNull()?.coerceAtLeast(0) ?: 0,
                    byHand = part.endsWith(BY_HAND),
                )
            }
        }

        private const val BY_HAND = "h"
    }
}

/**
 * Index of the step to show when a test is opened: the first open one the phone has counted
 * something for or complained about, or else the first open one. Null if nothing has been done yet
 * or everything is.
 */
internal fun currentStep(
    steps: List<Step>,
    progress: List<Progress>,
): Int? {
    val open = steps.indices.filterNot { progress[it].isTicked(steps[it]) }
    val begun = open.firstOrNull { progress[it].passes > 0 || progress[it].problem != null }
    return (begun ?: open.firstOrNull()).takeIf { progress.any { it != Progress() } }
}
