package io.github.aep9690.proofreader.recording

import java.nio.ByteBuffer
import java.util.Locale

/**
 * On-disk format of a depth recording (version [FORMAT_VERSION]); see docs/SPIKE.md.
 * `analysis/src/proofreader_analysis/recording.py` reads it. Change both together.
 *
 * Pure functions only, so they run in JVM unit tests.
 */
object RecordingFormat {
    const val FORMAT_VERSION = 6

    /** Written at Stop. */
    const val META = "meta.json"

    /** The same as known at the start; it stands in when the app never got to write [META]. */
    const val META_START = "meta-start.json"
    const val FRAMES = "frames.csv"
    const val DEPTH = "depth.u16"
    const val CONFIDENCE = "confidence.u8"

    /** The only file in a `ready-…` folder. */
    const val READY = "ready.json"

    /** One camera snapshot about this often while recording. */
    const val SNAPSHOT_INTERVAL_MS = 1000L

    /** File name of the camera snapshot taken with frame [index]. */
    fun snapshotName(index: Int): String = "snap-%06d.jpg".format(Locale.ROOT, index)

    val FRAME_COLUMNS =
        listOf(
            "index",
            "frame_timestamp_ns",
            "depth_timestamp_ns",
            "smooth_timestamp_ns",
            "tx",
            "ty",
            "tz",
            "qx",
            "qy",
            "qz",
            "qw",
            "fx",
            "fy",
            "cx",
            "cy",
            "image_width",
            "image_height",
            "tex_fx",
            "tex_fy",
            "tex_cx",
            "tex_cy",
            "tex_width",
            "tex_height",
            "snapshot",
            "pressure_hpa",
            "dough_x",
            "dough_y",
            "dough_z",
        )

    val CSV_HEADER: String = FRAME_COLUMNS.joinToString(",", postfix = "\n")

    /** One CSV row. Floats use [Float.toString], which round-trips exactly and ignores locale. */
    fun csvRow(
        index: Int,
        frame: FrameRecord,
    ): String =
        buildString {
            append(index).append(',')
            append(frame.frameTimestampNs).append(',')
            append(frame.depthTimestampNs).append(',')
            append(0) // smooth_timestamp_ns: smoothed depth is no longer recorded
            for (v in frame.translation) append(',').append(v)
            for (v in frame.rotation) append(',').append(v)
            appendIntrinsics(frame.image)
            appendIntrinsics(frame.texture)
            append(',').append(if (frame.snapshot != null) 1 else 0)
            // Empty (not "NaN") when there is no reading: unambiguous in any CSV reader.
            append(',')
            if (!frame.pressureHpa.isNaN()) append(frame.pressureHpa)
            if (frame.dough == null) append(",,,") else for (v in frame.dough) append(',').append(v)
            append('\n')
        }

    private fun StringBuilder.appendIntrinsics(k: Intrinsics) {
        append(',').append(k.fx).append(',').append(k.fy)
        append(',').append(k.cx).append(',').append(k.cy)
        append(',').append(k.width).append(',').append(k.height)
    }

    /** meta.json, and meta-start.json, where frameCount and droppedFrames are null. */
    fun metaJson(meta: RecordingMeta): String =
        buildString {
            append("{\n")
            field("format_version", FORMAT_VERSION.toString())
            field("app_version", jsonString(meta.appVersion))
            field("device", jsonString(meta.device))
            field("started_at", jsonString(meta.startedAt))
            field("scan_type", jsonString(meta.details.type.id))
            field("experiment", meta.details.experiment?.let(::jsonString) ?: "null")
            field("notes", jsonString(meta.details.notes))
            field("dough_weight_g", meta.details.doughWeightG?.toString() ?: "null")
            temperatures(meta.details.temperatures)
            field("depth_mode", jsonString(meta.settings.depthMode))
            field("focus_mode", jsonString(meta.settings.focusMode))
            field("camera", meta.settings.camera?.let(::cameraJson) ?: "null")
            field("smooth_depth", "false")
            field("snapshot_interval_ms", SNAPSHOT_INTERVAL_MS.toString())
            field("barometer", meta.barometer?.let(::jsonString) ?: "null")
            field("depth_width", meta.depthWidth.toString())
            field("depth_height", meta.depthHeight.toString())
            field("frame_count", meta.frameCount?.toString() ?: "null")
            field("dropped_frames", meta.droppedFrames?.toString() ?: "null", last = true)
            append("}\n")
        }

    /** ready.json: when the user judged the dough ready. */
    fun readyJson(mark: ReadyMark): String =
        buildString {
            append("{\n")
            field("format_version", FORMAT_VERSION.toString())
            field("app_version", jsonString(mark.appVersion))
            field("ready_at", jsonString(mark.readyAt))
            field("experiment", mark.experiment?.let(::jsonString) ?: "null")
            field("dough_weight_g", mark.doughWeightG?.toString() ?: "null")
            temperatures(mark.temperatures)
            field("notes", jsonString(mark.notes), last = true)
            append("}\n")
        }

    private fun StringBuilder.temperatures(t: Temperatures) {
        field("ambient_temp_c", t.ambientC?.toString() ?: "null")
        field("bowl_temp_c", t.bowlC?.toString() ?: "null")
        field("dough_temp_c", t.doughC?.toString() ?: "null")
    }

    private fun StringBuilder.field(
        name: String,
        json: String,
        last: Boolean = false,
    ) {
        append("  \"").append(name).append("\": ").append(json)
        append(if (last) "\n" else ",\n")
    }

    private fun cameraJson(c: CameraInfo): String =
        """{"image_width": ${c.imageWidth}, "image_height": ${c.imageHeight}, """ +
            """"texture_width": ${c.textureWidth}, "texture_height": ${c.textureHeight}, """ +
            """"fps_min": ${c.fpsMin}, "fps_max": ${c.fpsMax}, "depth_sensor": ${c.depthSensor}, """ +
            """"stereo": ${c.stereo}, "camera_id": ${jsonString(c.cameraId)}}"""

    /** JSON string literal with the escapes JSON requires. */
    fun jsonString(s: String): String =
        buildString {
            append('"')
            for (c in s) {
                when {
                    c == '"' -> append("\\\"")
                    c == '\\' -> append("\\\\")
                    c == '\n' -> append("\\n")
                    c == '\r' -> append("\\r")
                    c == '\t' -> append("\\t")
                    c < ' ' -> append("\\u%04x".format(c.code))
                    else -> append(c)
                }
            }
            append('"')
        }

    /**
     * Copies an image plane into a tightly packed array. Android image rows may be padded
     * ([rowStride] > `width * bytesPerPixel`); the file format has no padding.
     */
    fun packPlane(
        buffer: ByteBuffer,
        rowStride: Int,
        width: Int,
        height: Int,
        bytesPerPixel: Int,
    ): ByteArray {
        val rowBytes = width * bytesPerPixel
        require(rowStride >= rowBytes) { "rowStride $rowStride < row size $rowBytes" }
        val out = ByteArray(rowBytes * height)
        val src = buffer.duplicate()
        for (y in 0 until height) {
            src.position(y * rowStride)
            src.get(out, y * rowBytes, rowBytes)
        }
        return out
    }

    /**
     * Converts a YUV_420_888 camera image (three planes, any row and pixel strides) into NV21
     * (full Y plane, then interleaved V/U at half resolution), the layout `YuvImage` compresses.
     */
    fun yuvToNv21(
        y: Plane,
        u: Plane,
        v: Plane,
        width: Int,
        height: Int,
    ): ByteArray {
        val out = ByteArray(width * height + 2 * (width / 2) * (height / 2))
        val yb = y.buffer.duplicate()
        for (row in 0 until height) {
            for (col in 0 until width) {
                out[row * width + col] = yb.get(row * y.rowStride + col * y.pixelStride)
            }
        }
        var o = width * height
        val ub = u.buffer.duplicate()
        val vb = v.buffer.duplicate()
        for (row in 0 until height / 2) {
            for (col in 0 until width / 2) {
                out[o++] = vb.get(row * v.rowStride + col * v.pixelStride)
                out[o++] = ub.get(row * u.rowStride + col * u.pixelStride)
            }
        }
        return out
    }

    /** One plane of an Android image, as a plain value (testable without Android). */
    class Plane(
        val buffer: ByteBuffer,
        val rowStride: Int,
        val pixelStride: Int,
    )
}

/** Pinhole intrinsics in pixels of an image [width] × [height]. */
class Intrinsics(
    val fx: Float,
    val fy: Float,
    val cx: Float,
    val cy: Float,
    val width: Int,
    val height: Int,
)

/** A YUV_420_888 camera image (Y, U, V planes), to be compressed to JPEG by the writer. */
class Snapshot(
    val planes: List<RecordingFormat.Plane>,
    val width: Int,
    val height: Int,
) {
    fun nv21(): ByteArray = RecordingFormat.yuvToNv21(planes[0], planes[1], planes[2], width, height)
}

/** Camera data and depth for one frame, copied out of ARCore so it can cross threads. */
class FrameRecord(
    val frameTimestampNs: Long,
    val depthTimestampNs: Long,
    /** Camera-to-world translation, metres. */
    val translation: FloatArray,
    /** Camera-to-world rotation quaternion x, y, z, w. */
    val rotation: FloatArray,
    /** Intrinsics of the CPU camera image. */
    val image: Intrinsics,
    /** Intrinsics of the GPU camera texture (may have another size and aspect ratio). */
    val texture: Intrinsics,
    /** Raw depth image, little-endian uint16 millimetres, tightly packed. */
    val depth: ByteArray,
    /** Confidence image, uint8, tightly packed. */
    val confidence: ByteArray,
    val snapshot: Snapshot? = null,
    /** Latest barometer reading, hPa; NaN if none. */
    val pressureHpa: Float = Float.NaN,
    /** The point on the dough the user tapped: world x, y, z in metres; null if none. */
    val dough: FloatArray? = null,
)

/** The camera configuration ARCore is running (from `CameraConfig`). */
data class CameraInfo(
    val imageWidth: Int,
    val imageHeight: Int,
    val textureWidth: Int,
    val textureHeight: Int,
    val fpsMin: Int,
    val fpsMax: Int,
    val depthSensor: Boolean,
    /** ARCore uses a second camera (stereo) for depth. */
    val stereo: Boolean = false,
    /** Camera2 id of the physical camera. */
    val cameraId: String = "",
)

/** Capture settings in effect for a recording, as stored in meta.json. */
data class SettingsMeta(
    /** "automatic" or "raw_depth_only". */
    val depthMode: String,
    /** "auto" or "fixed". */
    val focusMode: String,
    val camera: CameraInfo?,
)

/** Contents of meta.json. */
data class RecordingMeta(
    val appVersion: String,
    val device: String,
    val startedAt: String,
    val details: ScanDetails,
    val settings: SettingsMeta,
    /** Barometer name, or null if the phone has none. */
    val barometer: String?,
    val depthWidth: Int,
    val depthHeight: Int,
    val frameCount: Int? = null,
    val droppedFrames: Int? = null,
)
