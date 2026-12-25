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

    /** The user's tap: ticks the step whatever the phone found, or starts it over. */
    fun toggled(step: Step): Progress = if (isTicked(step)) Progress() else copy(byHand = true, problem = null)

    fun after(
        event: TestEvent,
        step: Step,
    ): Progress =
        if (isTicked(step)) {
            this
        } else {
            when (val verdict = step.check?.judge(event)) {
                null -> this
                Verdict.Pass -> copy(passes = passes + 1, problem = null)
                is Verdict.Fail -> copy(problem = verdict.reason)
            }
        }

    companion object {
        /** For example "0,2,h": nothing yet, 2 passes, ticked by hand. */
        fun save(steps: List<Progress>): String =
            steps.joinToString(",") { if (it.byHand) BY_HAND else it.passes.toString() }

        /** Reads what [save] wrote; anything else counts as not done. Always returns [count] steps. */
        fun load(
            text: String?,
            count: Int,
        ): List<Progress> {
            val parts = text.orEmpty().split(',')
            return List(count) {
                val part = parts.getOrNull(it)
                Progress(passes = part?.toIntOrNull()?.coerceAtLeast(0) ?: 0, byHand = part == BY_HAND)
            }
        }

        private const val BY_HAND = "h"
    }
}
