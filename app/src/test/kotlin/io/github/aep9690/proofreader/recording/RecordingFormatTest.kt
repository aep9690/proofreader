package io.github.aep9690.proofreader.recording

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class RecordingFormatTest {
    private fun frame(
        snapshot: Snapshot? = null,
        pressure: Float = Float.NaN,
        dough: FloatArray? = null,
    ) = FrameRecord(
        frameTimestampNs = 123,
        depthTimestampNs = 120,
        translation = floatArrayOf(0.1f, -0.2f, 1.5f),
        rotation = floatArrayOf(0f, 0f, 0f, 1f),
        image = Intrinsics(1000.5f, 1001f, 960f, 720.25f, 1920, 1440),
        texture = Intrinsics(500f, 500f, 480f, 270f, 960, 540),
        depth = ByteArray(0),
        confidence = ByteArray(0),
        snapshot = snapshot,
        pressureHpa = pressure,
        dough = dough,
    )

    private val settings = SettingsMeta("raw_depth_only", "auto", null)

    @Test
    fun csvRowMatchesHeaderColumns() {
        val row = RecordingFormat.csvRow(7, frame())
        assertEquals(RecordingFormat.FRAME_COLUMNS.size, row.trimEnd('\n').split(',').size)
        assertEquals(
            "7,123,120,0,0.1,-0.2,1.5,0.0,0.0,0.0,1.0,1000.5,1001.0,960.0,720.25,1920,1440," +
                "500.0,500.0,480.0,270.0,960,540,0,,,,\n",
            row,
        )
    }

    @Test
    fun csvRowMarksSnapshot() {
        val row = RecordingFormat.csvRow(0, frame(Snapshot(emptyList(), 2, 2)))
        assertTrue(row.startsWith("0,123,120,0,"))
        assertTrue(row.endsWith(",1,,,,\n"))
    }

    @Test
    fun headerIsWhatThePythonLoaderExpects() {
        assertEquals(
            "index,frame_timestamp_ns,depth_timestamp_ns,smooth_timestamp_ns,tx,ty,tz,qx,qy,qz,qw," +
                "fx,fy,cx,cy,image_width,image_height,tex_fx,tex_fy,tex_cx,tex_cy,tex_width,tex_height," +
                "snapshot,pressure_hpa,dough_x,dough_y,dough_z\n",
            RecordingFormat.CSV_HEADER,
        )
    }

    @Test
    fun metaJsonHasVersionSettingsAndNullsWhileRecording() {
        val camera = CameraInfo(640, 480, 1920, 1080, 30, 30, depthSensor = false, cameraId = "0")
        val json =
            RecordingFormat.metaJson(
                RecordingMeta(
                    "0.1.5",
                    "Pixel \"11\" Pro",
                    "2026-12-17T07:00:00Z",
                    ScanDetails(
                        ScanType.START,
                        "box, 40 cm",
                        doughWeightG = 1080.0,
                        temperatures = Temperatures(ambientC = 21.5, bowlC = 24.0),
                    ),
                    settings.copy(camera = camera),
                    "Bosch BMP390",
                    160,
                    90,
                ),
            )
        assertTrue(json.contains(""""format_version": 6,"""))
        assertTrue(json.contains(""""barometer": "Bosch BMP390","""))
        assertTrue(json.contains(""""stereo": false, "camera_id": "0"}"""))
        assertTrue(json.contains(""""device": "Pixel \"11\" Pro","""))
        assertTrue(json.contains(""""notes": "box, 40 cm","""))
        assertTrue(json.contains(""""scan_type": "start_of_rise","""))
        assertTrue(json.contains(""""experiment": null,"""))
        assertTrue(json.contains(""""dough_weight_g": 1080.0,"""))
        assertTrue(json.contains(""""ambient_temp_c": 21.5,"""))
        assertTrue(json.contains(""""bowl_temp_c": 24.0,"""))
        assertTrue(json.contains(""""dough_temp_c": null,"""))
        assertTrue(json.contains(""""depth_mode": "raw_depth_only","""))
        assertTrue(json.contains(""""texture_width": 1920,"""))
        assertTrue(json.contains(""""depth_sensor": false, """))
        assertTrue(json.contains(""""smooth_depth": false,"""))
        assertTrue(json.contains(""""frame_count": null,"""))
        assertTrue(json.endsWith(""""dropped_frames": null""" + "\n}\n"))
    }

    @Test
    fun readyJsonIsWhatThePythonLoaderExpects() {
        val measured = Temperatures(doughC = 27.0)
        val mark = ReadyMark("0.1.70", "2026-12-24T21:05:00Z", "poke \"test\"", 1090.0, measured, "full_rise")
        assertEquals(
            """
            {
              "format_version": 6,
              "app_version": "0.1.70",
              "ready_at": "2026-12-24T21:05:00Z",
              "experiment": "full_rise",
              "dough_weight_g": 1090.0,
              "ambient_temp_c": null,
              "bowl_temp_c": null,
              "dough_temp_c": 27.0,
              "notes": "poke \"test\""
            }

            """.trimIndent(),
            RecordingFormat.readyJson(mark),
        )
    }

    @Test
    fun pressureIsWrittenWhenPresent() {
        assertTrue(RecordingFormat.csvRow(0, frame(pressure = 1013.25f)).endsWith(",0,1013.25,,,\n"))
    }

    @Test
    fun doughPointIsWrittenWhenMarked() {
        val row = RecordingFormat.csvRow(0, frame(dough = floatArrayOf(0.1f, -0.2f, 0.3f)))
        assertTrue(row.endsWith(",0,,0.1,-0.2,0.3\n"))
        assertEquals(RecordingFormat.FRAME_COLUMNS.size, row.trimEnd('\n').split(',').size)
    }

    @Test
    fun snapshotNamesSortByIndex() {
        assertEquals("snap-000042.jpg", RecordingFormat.snapshotName(42))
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

    @Test
    fun yuvToNv21HandlesPaddedRowsAndInterleavedChroma() {
        // 4x2 image. Y rows padded to 6 bytes. U and V share one interleaved buffer
        // (pixel stride 2), as on most phones: U at even offsets, V at odd ones.
        val y = byteArrayOf(1, 2, 3, 4, 0, 0, 5, 6, 7, 8, 0, 0)
        val uv = ByteBuffer.wrap(byteArrayOf(10, 20, 11, 21))
        val nv21 =
            RecordingFormat.yuvToNv21(
                RecordingFormat.Plane(ByteBuffer.wrap(y), rowStride = 6, pixelStride = 1),
                RecordingFormat.Plane(uv, rowStride = 4, pixelStride = 2),
                RecordingFormat.Plane(ByteBuffer.wrap(byteArrayOf(20, 11, 21)), rowStride = 4, pixelStride = 2),
                width = 4,
                height = 2,
            )
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 20, 10, 21, 11), nv21)
    }
}
