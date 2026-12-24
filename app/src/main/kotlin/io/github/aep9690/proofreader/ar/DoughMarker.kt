package io.github.aep9690.proofreader.ar

import android.opengl.Matrix
import com.google.ar.core.Anchor
import com.google.ar.core.Camera
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.NotTrackingException
import com.google.ar.core.exceptions.ResourceExhaustedException
import io.github.aep9690.proofreader.core.MeasureException
import io.github.aep9690.proofreader.core.TextureCamera
import io.github.aep9690.proofreader.core.WorldPoint
import io.github.aep9690.proofreader.core.pixelToWorld
import java.util.concurrent.atomic.AtomicReference

/** A position on the camera view, as fractions of its width and height from the top left. */
data class ViewPoint(
    val x: Float,
    val y: Float,
)

/**
 * The spot on the dough the user tapped. It is an ARCore anchor, so when ARCore corrects its
 * world frame the spot moves along. Everything except [tap] runs on the GL thread.
 */
class DoughMarker {
    private val request = AtomicReference<FloatArray?>(null)

    private var owner: Session? = null
    private var anchor: Anchor? = null

    /** Marks what is at this position (view pixels), once there is depth for it. */
    fun tap(
        x: Float,
        y: Float,
    ) = request.set(floatArrayOf(x, y))

    /** Handles a pending tap. Returns false if the tapped spot has no depth. */
    fun update(
        session: Session,
        frame: Frame,
        depth: ByteArray,
        depthWidth: Int,
    ): Boolean {
        if (owner !== session) replace(session, null)
        val tracking = frame.camera.trackingState == TrackingState.TRACKING
        val view = if (tracking) request.getAndSet(null) else null
        return view == null || place(session, frame, depth, depthWidth, view)
    }

    private fun place(
        session: Session,
        frame: Frame,
        depth: ByteArray,
        depthWidth: Int,
        view: FloatArray,
    ): Boolean {
        val uv = FloatArray(2)
        frame.transformCoordinates2d(Coordinates2d.VIEW, view, Coordinates2d.TEXTURE_NORMALIZED, uv)
        val new =
            try {
                locate(frame.camera, depth, depthWidth, uv)
                    ?.let { session.createAnchor(Pose.makeTranslation(it.x, it.y, it.z)) }
            } catch (_: NotTrackingException) {
                null
            } catch (_: ResourceExhaustedException) {
                null
            }
        if (new != null) replace(session, new)
        return new != null
    }

    /** World position in metres, or null if nothing is marked or ARCore lost it. */
    fun world(): FloatArray? = anchor?.takeIf { it.trackingState == TrackingState.TRACKING }?.pose?.translation

    /** Where the spot is on the camera view now, or null if it isn't in front of the camera. */
    fun onView(camera: Camera): ViewPoint? {
        val p = world() ?: return null
        val view = FloatArray(MATRIX)
        val projection = FloatArray(MATRIX)
        camera.getViewMatrix(view, 0)
        camera.getProjectionMatrix(projection, 0, NEAR_M, FAR_M)
        val eye = FloatArray(VECTOR)
        val clip = FloatArray(VECTOR)
        Matrix.multiplyMV(eye, 0, view, 0, floatArrayOf(p[0], p[1], p[2], 1f), 0)
        Matrix.multiplyMV(clip, 0, projection, 0, eye, 0)
        val w = clip[VECTOR - 1]
        return if (w <= 0f) null else ViewPoint((clip[0] / w + 1) / 2, (1 - clip[1] / w) / 2)
    }

    private fun replace(
        session: Session,
        new: Anchor?,
    ) {
        // An anchor of a closed session is gone already.
        if (owner === session) anchor?.detach()
        owner = session
        anchor = new
    }

    private companion object {
        const val MATRIX = 16
        const val VECTOR = 4
        const val NEAR_M = 0.05f
        const val FAR_M = 10f

        fun locate(
            camera: Camera,
            depth: ByteArray,
            width: Int,
            uv: FloatArray,
        ): WorldPoint? {
            val k = camera.textureIntrinsics
            val (w, h) = k.imageDimensions
            val (fx, fy) = k.focalLength
            val (cx, cy) = k.principalPoint
            val pose = camera.pose
            val texture =
                TextureCamera(
                    fx = fx,
                    fy = fy,
                    cx = cx,
                    cy = cy,
                    width = w.toUInt(),
                    height = h.toUInt(),
                    translation = pose.translation.asList(),
                    rotation = pose.rotationQuaternion.asList(),
                )
            return try {
                pixelToWorld(depth, width.toUInt(), uv[0], uv[1], texture)
            } catch (_: MeasureException) {
                null
            } catch (_: LinkageError) {
                null // the Rust core did not load; the screen says so
            }
        }
    }
}
