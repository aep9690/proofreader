package io.github.aep9690.proofreader.recording

/**
 * How evenly a recording's frames cover it. All times are nanoseconds from the same clock. Frames
 * come from the camera thread and the stop from another, hence the locks.
 */
class Coverage(
    startNs: Long,
) {
    private var lastNs = startNs
    private var longestNs = 0L

    /** Frames that know where the marked spot is. */
    @get:Synchronized
    var markedFrames = 0
        private set

    /** Longest time without a frame, from start to stop, in seconds. */
    @get:Synchronized
    val longestGapS: Double get() = longestNs / NS_PER_S

    @Synchronized
    fun frame(
        nowNs: Long,
        marked: Boolean,
    ) {
        stop(nowNs)
        lastNs = nowNs
        if (marked) markedFrames++
    }

    @Synchronized
    fun stop(nowNs: Long) {
        longestNs = maxOf(longestNs, nowNs - lastNs)
    }

    private companion object {
        const val NS_PER_S = 1e9
    }
}
