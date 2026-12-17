package io.github.aep9690.proofreader.recording

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class RecordingFormatTest {
    private fun frame() =
        FrameRecord(
            frameTimestampNs = 123,
            depthTimestampNs = 120,
            translation = floatArrayOf(0.1f, -0.2f, 1.5f),
            rotation = floatArrayOf(0f, 0f, 0f, 1f),
            focalLength = floatArrayOf(1000.5f, 1001f),
            principalPoint = floatArrayOf(960f, 720.25f),
            imageWidth = 1920,
            imageHeight = 1440,
            depth = ByteArray(0),
            confidence = ByteArray(0),
        )

    @Test
    fun csvRowMatchesHeaderColumns() {
        val row = RecordingFormat.csvRow(7, frame())
        assertEquals(RecordingFormat.FRAME_COLUMNS.size, row.trimEnd().split(',').size)
        assertEquals("7,123,120,0.1,-0.2,1.5,0.0,0.0,0.0,1.0,1000.5,1001.0,960.0,720.25,1920,1440\n", row)
    }

    @Test
    fun headerIsWhatThePythonLoaderExpects() {
        assertEquals(
            "index,frame_timestamp_ns,depth_timestamp_ns,tx,ty,tz,qx,qy,qz,qw,fx,fy,cx,cy,image_width,image_height\n",
            RecordingFormat.CSV_HEADER,
        )
    }

    @Test
    fun metaJsonHasVersionAndNullsWhileRecording() {
        val json =
            RecordingFormat.metaJson(
                RecordingMeta("0.1.5", "Pixel \"11\" Pro", "2026-12-17T07:00:00Z", 256, 192),
            )
        assertTrue(json.contains("\"format_version\": 1,"))
        assertTrue(json.contains(""""device": "Pixel \"11\" Pro","""))
        assertTrue(json.contains("\"frame_count\": null,"))
    }

    @Test
    fun jsonStringEscapesControlCharacters() {
        assertEquals(""""a\\b\n\u0001"""", RecordingFormat.jsonString("a\\b\n\u0001"))
    }

    @Test
    fun packPlaneRemovesRowPadding() {
        // 2x2 image, 2 bytes per pixel, rows padded to 6 bytes.
        val padded = byteArrayOf(1, 2, 3, 4, 0, 0, 5, 6, 7, 8, 0, 0)
        val packed =
            RecordingFormat.packPlane(
                ByteBuffer.wrap(padded),
                rowStride = 6,
                width = 2,
                height = 2,
                bytesPerPixel = 2,
            )
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), packed)
    }

    @Test
    fun packPlaneLeavesSourceBufferPositionAlone() {
        val buf = ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4))
        RecordingFormat.packPlane(buf, rowStride = 2, width = 2, height = 2, bytesPerPixel = 1)
        assertEquals(0, buf.position())
    }
}
