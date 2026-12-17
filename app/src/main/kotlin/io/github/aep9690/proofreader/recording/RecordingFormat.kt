package io.github.aep9690.proofreader.recording

import java.nio.ByteBuffer

/**
 * On-disk format of a depth recording (version [FORMAT_VERSION]); see docs/SPIKE.md.
 * `analysis/src/proofreader_analysis/recording.py` reads it. Change both together.
 *
 * Pure functions only, so they run in JVM unit tests.
 */
object RecordingFormat {
    const val FORMAT_VERSION = 1

    const val META = "meta.json"
    const val FRAMES = "frames.csv"
    const val DEPTH = "depth.u16"
    const val CONFIDENCE = "confidence.u8"

    val FRAME_COLUMNS =
        listOf(
            "index",
            "frame_timestamp_ns",
            "depth_timestamp_ns",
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
            append(frame.depthTimestampNs)
            for (v in frame.translation) append(',').append(v)
            for (v in frame.rotation) append(',').append(v)
            append(',').append(frame.focalLength[0]).append(',').append(frame.focalLength[1])
            append(',').append(frame.principalPoint[0]).append(',').append(frame.principalPoint[1])
            append(',').append(frame.imageWidth).append(',').append(frame.imageHeight)
            append('\n')
        }

    /** meta.json. [frameCount] and [droppedFrames] are null while still recording. */
    fun metaJson(meta: RecordingMeta): String =
        buildString {
            append("{\n")
            append("  \"format_version\": ").append(FORMAT_VERSION).append(",\n")
            append("  \"app_version\": ").append(jsonString(meta.appVersion)).append(",\n")
            append("  \"device\": ").append(jsonString(meta.device)).append(",\n")
            append("  \"started_at\": ").append(jsonString(meta.startedAt)).append(",\n")
            append("  \"depth_width\": ").append(meta.depthWidth).append(",\n")
            append("  \"depth_height\": ").append(meta.depthHeight).append(",\n")
            append("  \"frame_count\": ").append(meta.frameCount ?: "null").append(",\n")
            append("  \"dropped_frames\": ").append(meta.droppedFrames ?: "null").append("\n")
            append("}\n")
        }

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
}

/** Camera data and depth for one frame, copied out of ARCore so it can cross threads. */
class FrameRecord(
    val frameTimestampNs: Long,
    val depthTimestampNs: Long,
    /** Camera-to-world translation, metres. */
    val translation: FloatArray,
    /** Camera-to-world rotation quaternion x, y, z, w. */
    val rotation: FloatArray,
    /** fx, fy in pixels of the CPU camera image. */
    val focalLength: FloatArray,
    /** cx, cy in pixels of the CPU camera image. */
    val principalPoint: FloatArray,
    val imageWidth: Int,
    val imageHeight: Int,
    /** Depth image, little-endian uint16 millimetres, tightly packed. */
    val depth: ByteArray,
    /** Confidence image, uint8, tightly packed. */
    val confidence: ByteArray,
)

/** Contents of meta.json. */
data class RecordingMeta(
    val appVersion: String,
    val device: String,
    val startedAt: String,
    val depthWidth: Int,
    val depthHeight: Int,
    val frameCount: Int? = null,
    val droppedFrames: Int? = null,
)
