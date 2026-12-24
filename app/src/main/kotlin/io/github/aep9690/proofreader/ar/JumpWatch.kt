package io.github.aep9690.proofreader.ar

import com.google.ar.core.Frame
import com.google.ar.core.TrackingState
import io.github.aep9690.proofreader.core.isTrackingJump
import kotlin.math.sqrt

/**
 * Watches the camera position for jumps. GL thread only. Compares positions 0.1 s apart, like the
 * frames of a recording, which the limit was chosen on.
 */
class JumpWatch {
    private var last: FloatArray? = null
    private var lastNs = 0L

    /** True if the camera jumped since the last position compared. */
    fun jumped(frame: Frame): Boolean {
        val due = frame.timestamp - lastNs >= INTERVAL_NS
        if (!due || frame.camera.trackingState != TrackingState.TRACKING) return false
        val now = frame.camera.pose.translation
        val before = last ?: now
        val dt = (frame.timestamp - lastNs) / NS_PER_S
        last = now
        lastNs = frame.timestamp
        val (dx, dy, dz) = FloatArray(now.size) { now[it] - before[it] }
        return tooFast(sqrt(dx * dx + dy * dy + dz * dz), dt)
    }

    private fun tooFast(
        distanceM: Float,
        dtS: Float,
    ): Boolean =
        try {
            isTrackingJump(distanceM, dtS)
        } catch (_: LinkageError) {
            false // the Rust core did not load; the screen says so
        }

    private companion object {
        const val NS_PER_S = 1e9f
        const val INTERVAL_NS = 100_000_000L
    }
}
