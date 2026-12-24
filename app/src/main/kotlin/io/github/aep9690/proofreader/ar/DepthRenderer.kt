package io.github.aep9690.proofreader.ar

import android.media.Image
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import androidx.tracing.trace
import com.google.ar.core.CameraIntrinsics
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.NotTrackingException
import com.google.ar.core.exceptions.NotYetAvailableException
import com.google.ar.core.exceptions.ResourceExhaustedException
import io.github.aep9690.proofreader.core.MeasureException
import io.github.aep9690.proofreader.core.centerDistanceMm
import io.github.aep9690.proofreader.recording.FrameRecord
import io.github.aep9690.proofreader.recording.Intrinsics
import io.github.aep9690.proofreader.recording.RecordingFormat
import io.github.aep9690.proofreader.recording.RecordingWriter
import io.github.aep9690.proofreader.recording.Snapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** What the renderer reports to the UI, a few times per second. */
data class ArStatus(
    val tracking: String = "Starting camera…",
    val depthWidth: Int = 0,
    val depthHeight: Int = 0,
    /** Median distance to what the camera points at, millimetres; null without depth there. */
    val distanceMm: Int? = null,
    val framesWritten: Int = 0,
    val framesDropped: Int = 0,
    /** The user has marked the dough and ARCore still knows where it is. */
    val doughMarked: Boolean = false,
    /** The last tap was somewhere without depth. */
    val tapMissed: Boolean = false,
    /** The camera position jumped during this recording, which spoils it. */
    val jumped: Boolean = false,
    /** Time since the current recording started; 0 when not recording. */
    val recordingSeconds: Int = 0,
    val error: String? = null,
) {
    val hasDepth: Boolean get() = depthWidth > 0
}

/**
 * Runs on the GL thread: updates the ARCore session each frame, draws the camera image with
 * the raw depth tinted over it, and hands new depth frames to the active [writer].
 */
class DepthRenderer(
    private val displayRotation: () -> Int,
    /** Latest air pressure in hPa (NaN if none), stored with each recorded frame. */
    private val pressureHpa: () -> Float = { Float.NaN },
) : GLSurfaceView.Renderer {
    /** Set by the UI thread. Swapped only while the GL thread is paused or between frames. */
    @Volatile var session: Session? = null

    /** Non-null while recording. */
    @Volatile var writer: RecordingWriter? = null

    @Volatile var showDepth: Boolean = true

    private val statusFlow = MutableStateFlow(ArStatus())
    val status: StateFlow<ArStatus> = statusFlow

    /** The tapped spot on the dough. */
    val dough = DoughMarker()
    private val doughViewFlow = MutableStateFlow<ViewPoint?>(null)

    /** Where the tapped spot is on the camera view, updated every frame; null if not visible. */
    val doughOnView: StateFlow<ViewPoint?> = doughViewFlow

    private val jumpWatch = JumpWatch()
    private var jumped = false
    private var tapMissed = false

    private var cameraTexture = 0
    private var depthTexture = 0
    private var confidenceTexture = 0
    private var program = 0
    private var textureBoundToSession: Session? = null
    private var viewportWidth = 0
    private var viewportHeight = 0
    private var lastDepthTimestamp = -1L
    private var lastStatusNs = 0L
    private var lastSnapshotNs = 0L
    private var timedWriter: RecordingWriter? = null
    private var recordingStartNs = 0L
    private var depthUpload: ByteBuffer = ByteBuffer.allocateDirect(0)
    private var confUpload: ByteBuffer = ByteBuffer.allocateDirect(0)

    private val quadPositions = floatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val quadTexCoords = floatBuffer(FloatArray(8))

    override fun onSurfaceCreated(
        gl: GL10?,
        config: EGLConfig?,
    ) {
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        val textures = IntArray(TEXTURE_COUNT)
        GLES30.glGenTextures(TEXTURE_COUNT, textures, 0)
        cameraTexture = textures[0]
        depthTexture = textures[1]
        confidenceTexture = textures[2]
        configureTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture, GLES30.GL_LINEAR)
        // NEAREST: depth is packed into two bytes; interpolating them would produce nonsense.
        configureTexture(GLES30.GL_TEXTURE_2D, depthTexture, GLES30.GL_NEAREST)
        configureTexture(GLES30.GL_TEXTURE_2D, confidenceTexture, GLES30.GL_NEAREST)
        program = Shaders.program(Shaders.VERTEX, Shaders.FRAGMENT)
        textureBoundToSession = null
    }

    override fun onSurfaceChanged(
        gl: GL10?,
        width: Int,
        height: Int,
    ) {
        GLES30.glViewport(0, 0, width, height)
        viewportWidth = width
        viewportHeight = height
        session?.setDisplayGeometry(displayRotation(), width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        val session = session ?: return
        val rebound = textureBoundToSession !== session
        if (rebound) {
            session.setCameraTextureName(cameraTexture)
            session.setDisplayGeometry(displayRotation(), viewportWidth, viewportHeight)
            textureBoundToSession = session
        }
        val frame =
            try {
                trace("Proofreader.session.update") { session.update() }
            } catch (e: CameraNotAvailableException) {
                statusFlow.value = statusFlow.value.copy(error = "Camera not available: ${e.message}")
                return
            }
        if (rebound || frame.hasDisplayGeometryChanged() || frame.timestamp == 0L) {
            updateTexCoords(frame)
        }
        noteWriter()
        if (jumpWatch.jumped(frame) && timedWriter != null) jumped = true
        val depth = trace("Proofreader.depth") { acquireDepth(session, frame) }
        draw(depth != null)
        publishStatus(frame, depth)
        doughViewFlow.value = dough.onView(frame.camera)
    }

    private class Depth(
        val width: Int,
        val height: Int,
        val timestampNs: Long,
        val depth: ByteArray,
        val confidence: ByteArray,
    )

    /** Copies the latest raw depth and confidence images, uploads them, records if new. */
    private fun acquireDepth(
        session: Session,
        frame: Frame,
    ): Depth? {
        val depth = copyDepth(frame) ?: return null
        upload(depth)
        tapMissed = !dough.update(session, frame, depth.depth, depth.width) || (tapMissed && dough.world() == null)
        if (depth.timestampNs != lastDepthTimestamp) {
            lastDepthTimestamp = depth.timestampNs
            record(frame, depth)
        }
        return depth
    }

    private fun record(
        frame: Frame,
        depth: Depth,
    ) {
        val writer = writer ?: return
        val camera = frame.camera
        if (camera.trackingState != TrackingState.TRACKING) return
        val pose = camera.pose
        writer.offer(
            FrameRecord(
                frameTimestampNs = frame.timestamp,
                depthTimestampNs = depth.timestampNs,
                translation = pose.translation,
                rotation = pose.rotationQuaternion,
                image = intrinsics(camera.imageIntrinsics),
                texture = intrinsics(camera.textureIntrinsics),
                depth = depth.depth,
                confidence = depth.confidence,
                snapshot = trace("Proofreader.snapshot") { snapshotIfDue(frame) },
                pressureHpa = pressureHpa(),
                dough = dough.world(),
            ),
        )
    }

    /**
     * A copy of the CPU camera image, at most once per [RecordingFormat.SNAPSHOT_INTERVAL_MS].
     * Only bulk copies here; the writer thread converts and compresses it.
     */
    private fun snapshotIfDue(frame: Frame): Snapshot? {
        if (frame.timestamp - lastSnapshotNs < RecordingFormat.SNAPSHOT_INTERVAL_MS * NS_PER_MS) return null
        return try {
            frame.acquireCameraImage().use { image ->
                lastSnapshotNs = frame.timestamp
                Snapshot(image.planes.map(::copyPlane), image.width, image.height)
            }
        } catch (_: NotYetAvailableException) {
            null
        } catch (_: ResourceExhaustedException) {
            null
        }
    }

    private fun upload(depth: Depth) {
        depthUpload = refill(depthUpload, depth.depth)
        confUpload = refill(confUpload, depth.confidence)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTexture)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            GLES30.GL_RG8,
            depth.width,
            depth.height,
            0,
            GLES30.GL_RG,
            GLES30.GL_UNSIGNED_BYTE,
            depthUpload,
        )
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, confidenceTexture)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            GLES30.GL_R8,
            depth.width,
            depth.height,
            0,
            GLES30.GL_RED,
            GLES30.GL_UNSIGNED_BYTE,
            confUpload,
        )
    }

    private fun draw(hasDepth: Boolean) {
        GLES30.glUseProgram(program)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTexture)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, confidenceTexture)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "u_Camera"), 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "u_Depth"), 1)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "u_Confidence"), 2)
        GLES30.glUniform1f(
            GLES30.glGetUniformLocation(program, "u_ShowDepth"),
            if (showDepth && hasDepth) 1f else 0f,
        )
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, quadPositions)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 0, quadTexCoords)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, QUAD_VERTICES)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
    }

    /** Maps the screen quad to camera-texture coordinates (handles rotation and cropping). */
    private fun updateTexCoords(frame: Frame) {
        quadPositions.rewind()
        quadTexCoords.rewind()
        frame.transformCoordinates2d(
            Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES,
            quadPositions,
            Coordinates2d.TEXTURE_NORMALIZED,
            quadTexCoords,
        )
        quadPositions.rewind()
        quadTexCoords.rewind()
    }

    /** Restarts the timer and the jump warning when a recording starts. */
    private fun noteWriter() {
        val w = writer
        if (w === timedWriter) return
        timedWriter = w
        recordingStartNs = System.nanoTime()
        if (w != null) jumped = false
    }

    private fun publishStatus(
        frame: Frame,
        depth: Depth?,
    ) {
        val now = System.nanoTime()
        if (now - lastStatusNs < STATUS_INTERVAL_NS) return
        lastStatusNs = now
        val camera = frame.camera
        val tracking =
            when (camera.trackingState) {
                TrackingState.TRACKING -> "Tracking"
                TrackingState.PAUSED -> "Not tracking: ${camera.trackingFailureReason.name.lowercase()}"
                else -> "Tracking stopped"
            }
        val w = writer
        statusFlow.value =
            ArStatus(
                tracking = tracking,
                depthWidth = depth?.width ?: statusFlow.value.depthWidth,
                depthHeight = depth?.height ?: statusFlow.value.depthHeight,
                distanceMm = depth?.let { distance(it) },
                doughMarked = dough.world() != null,
                tapMissed = tapMissed,
                jumped = jumped,
                framesWritten = w?.framesWritten ?: 0,
                framesDropped = w?.framesDropped ?: 0,
                recordingSeconds = if (w == null) 0 else ((now - recordingStartNs) / NS_PER_S).toInt(),
                error = w?.error?.let { "Recording failed: ${it.message}" },
            )
    }

    private companion object {
        const val STATUS_INTERVAL_NS = 200_000_000L
        const val NS_PER_MS = 1_000_000L
        const val NS_PER_S = 1_000_000_000L
        const val TEXTURE_COUNT = 3 // camera, depth, confidence
        const val DEPTH_BYTES = 2 // uint16 millimetres
        const val CONFIDENCE_BYTES = 1
        const val QUAD_VERTICES = 4 // full-screen quad as a triangle strip

        /** Null too when the Rust core did not load: the screen reports that, recording still works. */
        fun distance(depth: Depth): Int? =
            try {
                centerDistanceMm(depth.depth, depth.width.toUInt())?.toInt()
            } catch (_: MeasureException) {
                null
            } catch (_: LinkageError) {
                null
            }

        /** The latest raw depth and confidence images, or null if ARCore has none. */
        fun copyDepth(frame: Frame): Depth? =
            try {
                frame.acquireRawDepthImage16Bits().use { d ->
                    frame.acquireRawDepthConfidenceImage().use { c ->
                        val dp = d.planes[0]
                        val cp = c.planes[0]
                        Depth(
                            d.width,
                            d.height,
                            d.timestamp,
                            RecordingFormat.packPlane(dp.buffer, dp.rowStride, d.width, d.height, DEPTH_BYTES),
                            RecordingFormat.packPlane(cp.buffer, cp.rowStride, c.width, c.height, CONFIDENCE_BYTES),
                        )
                    }
                }
            } catch (_: NotYetAvailableException) {
                null
            } catch (_: NotTrackingException) {
                null // documented for lost tracking
            }

        fun configureTexture(
            target: Int,
            texture: Int,
            filter: Int,
        ) {
            GLES30.glBindTexture(target, texture)
            GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MIN_FILTER, filter)
            GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MAG_FILTER, filter)
        }

        fun intrinsics(k: CameraIntrinsics): Intrinsics {
            val f = k.focalLength
            val c = k.principalPoint
            val size = k.imageDimensions
            return Intrinsics(f[0], f[1], c[0], c[1], size[0], size[1])
        }

        fun copyPlane(p: Image.Plane): RecordingFormat.Plane {
            val src = p.buffer.duplicate()
            val copy = ByteBuffer.allocate(src.remaining())
            copy.put(src)
            copy.flip()
            return RecordingFormat.Plane(copy, p.rowStride, p.pixelStride)
        }

        fun floatBuffer(values: FloatArray): FloatBuffer =
            ByteBuffer
                .allocateDirect(values.size * Float.SIZE_BYTES)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .apply {
                    put(values)
                    rewind()
                }

        /** Reuses [buf] when big enough; GL needs a direct buffer. */
        fun refill(
            buf: ByteBuffer,
            data: ByteArray,
        ): ByteBuffer {
            val out = if (buf.capacity() >= data.size) buf else ByteBuffer.allocateDirect(data.size)
            out.clear()
            out.put(data)
            out.flip()
            return out
        }
    }
}
