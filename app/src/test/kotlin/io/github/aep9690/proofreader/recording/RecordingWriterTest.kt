package io.github.aep9690.proofreader.recording

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

class RecordingWriterTest {
    /**
     * Files in memory. Writing fails once all of them together hold [capacity] bytes, or the file
     * [cutShort] holds a few.
     */
    private class FakeFiles(
        @Volatile var capacity: Int = Int.MAX_VALUE,
        val refuse: String? = null,
        val unpublishable: String? = null,
        val cutShort: String? = null,
    ) : RecordingFiles {
        val content = linkedMapOf<String, ByteArrayOutputStream>()
        val published = mutableListOf<String>()

        override fun create(
            file: String,
            mime: String,
        ): RecordingFile {
            if (file == refuse) throw IOException("refused $file")
            content[file] = ByteArrayOutputStream()
            return FakeFile(file)
        }

        private inner class FakeFile(
            val name: String,
        ) : RecordingFile {
            override fun open(): OutputStream {
                val bytes = content.getValue(name)
                bytes.reset()
                return object : OutputStream() {
                    override fun write(b: Int) {
                        if (content.values.sumOf { it.size() } >= capacity) throw IOException("full")
                        if (name == cutShort && bytes.size() >= CUT_BYTES) throw IOException("cut short")
                        bytes.write(b)
                    }
                }
            }

            override fun publish() {
                if (name == unpublishable) throw IOException("cannot publish $name")
                published += name
            }

            override fun delete() {
                content -= name
            }
        }
    }

    private val meta =
        RecordingMeta(
            appVersion = "1",
            device = "phone",
            startedAt = "2026-12-24T00:00:00Z",
            details = ScanDetails(ScanType.START, "first"),
            settings = SettingsMeta("raw_depth_only", "auto", null),
            barometer = null,
            depthWidth = 2,
            depthHeight = 1,
        )

    private fun frame(
        value: Byte,
        dough: FloatArray? = null,
    ) = FrameRecord(
        frameTimestampNs = 1,
        depthTimestampNs = 1,
        translation = FloatArray(3),
        rotation = FloatArray(4),
        image = Intrinsics(1f, 1f, 1f, 1f, 2, 1),
        texture = Intrinsics(1f, 1f, 1f, 1f, 2, 1),
        depth = ByteArray(4) { value },
        confidence = ByteArray(2) { value },
        snapshot = null,
        dough = dough,
    )

    /** Waits for the first flush. */
    private fun awaitHeader(files: FakeFiles) {
        val csv = files.content.getValue("frames.csv")
        while (csv.size() < RecordingFormat.CSV_HEADER.length) Thread.sleep(1)
    }

    private fun start(files: RecordingFiles) = RecordingWriter.start(files, meta, CoroutineScope(Dispatchers.IO))

    @Test
    fun writesEverythingAndPublishes() =
        runBlocking {
            val files = FakeFiles()
            val writer = start(files)
            for (i in 1..3) assertTrue(writer.offer(frame(i.toByte(), dough = FloatArray(3).takeIf { i > 1 })))
            writer.finish(ScanDetails(ScanType.START, "last"))
            assertNull(writer.error)
            assertEquals(2, writer.coverage.markedFrames)
            val depth =
                files.content
                    .getValue("depth.u16")
                    .toByteArray()
                    .toList()
            assertEquals(listOf<Byte>(1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3), depth)
            val json = files.content.getValue("meta.json").toString()
            assertTrue(json, "last" in json && "\"frame_count\": 3" in json)
            val first = files.content.getValue("meta-start.json").toString()
            assertTrue(first, "first" in first && "\"frame_count\": null" in first)
            assertEquals(files.content.keys, files.published.toSet())
        }

    @Test
    fun fullStorageKeepsTheFirstMetadataAndPublishes() =
        runBlocking {
            val files = FakeFiles()
            val writer = start(files)
            assertTrue(writer.offer(frame(1)))
            // Wait for the first flush, then let storage fill up.
            awaitHeader(files)
            files.capacity = 0
            Thread.sleep(FLUSH_MS)
            writer.offer(frame(2))
            writer.finish(ScanDetails(ScanType.START, "last"))
            assertNotNull(writer.error)
            assertTrue("first" in files.content.getValue("meta-start.json").toString())
            assertEquals(files.content.keys, files.published.toSet())
        }

    @Test
    fun failedMetadataAtStopLeavesTheFirstOneWhole() =
        runBlocking {
            for (files in listOf(FakeFiles(refuse = "meta.json"), FakeFiles(cutShort = "meta.json"))) {
                val writer = start(files)
                writer.offer(frame(1))
                writer.finish(ScanDetails(ScanType.START, "last"))
                assertNotNull(writer.error)
                assertEquals(RecordingFormat.metaJson(meta), files.content.getValue("meta-start.json").toString())
                assertEquals(files.content.keys, files.published.toSet())
            }
        }

    @Test
    fun closingAfterAFailedFlushWritesNothingTwice() =
        runBlocking {
            val files = FakeFiles()
            val writer = start(files)
            awaitHeader(files)
            // Room for half of the first depth image, and for everything again before the files close.
            files.capacity = files.content.values.sumOf { it.size() } + 2
            Thread.sleep(FLUSH_MS)
            assertTrue(writer.offer(frame(1)))
            while (writer.error == null) Thread.sleep(1)
            files.capacity = Int.MAX_VALUE
            writer.finish()
            assertEquals(
                listOf<Byte>(1, 1),
                files.content
                    .getValue("depth.u16")
                    .toByteArray()
                    .toList(),
            )
        }

    @Test
    fun oneUnpublishableFileDoesNotStopTheOthers() =
        runBlocking {
            val files = FakeFiles(unpublishable = "depth.u16")
            val writer = start(files)
            writer.finish()
            assertNotNull(writer.error)
            assertEquals(files.content.keys - "depth.u16", files.published.toSet())
        }

    @Test
    fun failedStartLeavesNoFiles() {
        val files = FakeFiles(refuse = "meta-start.json")
        assertThrows(IOException::class.java) { start(files) }
        assertTrue(files.content.isEmpty())
    }

    @Test
    fun mediaStoreFailuresBecomeIoExceptions() {
        assertThrows(IOException::class.java) { mediaStore<Unit> { throw IllegalStateException("gone") } }
    }

    private companion object {
        /** Longer than the writer's flush interval. */
        const val FLUSH_MS = 1100L
        const val CUT_BYTES = 10
    }

    @Test
    fun smallFileIsWrittenAndPublished() {
        val files = FakeFiles()
        files.writeWhole("ready.json", "application/json", "{}")
        assertEquals("{}", files.content.getValue("ready.json").toString())
        assertEquals(listOf("ready.json"), files.published)
    }

    @Test
    fun smallFileThatFailsIsRemoved() {
        for (files in listOf(FakeFiles(capacity = 1), FakeFiles(unpublishable = "ready.json"))) {
            assertThrows(IOException::class.java) { files.writeWhole("ready.json", "application/json", "{}") }
            assertTrue(files.content.isEmpty())
        }
    }
}
