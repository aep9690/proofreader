package io.github.aep9690.proofreader.recording

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger

/**
 * Writes one recording into `Download/Proofreader/<name>/` through MediaStore, so the files
 * are visible to `adb pull /sdcard/Download/Proofreader` and the Files app without any
 * storage permission.
 *
 * [offer] is called on the camera/GL thread and never blocks: frames go into a bounded queue
 * that a background coroutine drains to disk. If the disk falls behind, frames are dropped
 * and counted rather than stalling the camera. Camera snapshots are JPEG-compressed on the
 * writer's thread too.
 *
 * Files are flushed about once a second, so if the app is killed the recording is readable up to
 * then; [Recordings.recoverUnfinished] publishes it at the next start.
 */
class RecordingWriter private constructor(
    private val opened: Opened,
    private val meta: RecordingMeta,
    scope: CoroutineScope,
) {
    private val queue = Channel<FrameRecord>(capacity = QUEUE_FRAMES)
    private val written = AtomicInteger(0)
    private val dropped = AtomicInteger(0)
    val coverage = Coverage(System.nanoTime())

    @Volatile var error: Throwable? = null
        private set

    /** The details given at the start. */
    val startDetails: ScanDetails get() = meta.details

    val framesWritten: Int get() = written.get()
    val framesDropped: Int get() = dropped.get()

    private val depthOut = opened.depth
    private val confOut = opened.confidence
    private val csvOut = opened.csv

    private val drainJob: Job =
        scope.launch(Dispatchers.IO) {
            try {
                writeMeta(opened.metaStart, meta)
                csvOut.write(RecordingFormat.CSV_HEADER.toByteArray())
                flushAll()
                var lastFlush = System.nanoTime()
                for (frame in queue) {
                    val index = written.get()
                    depthOut.write(frame.depth)
                    confOut.write(frame.confidence)
                    frame.snapshot?.let { writeSnapshot(index, it) }
                    csvOut.write(RecordingFormat.csvRow(index, frame).toByteArray())
                    written.incrementAndGet()
                    if (System.nanoTime() - lastFlush >= FLUSH_INTERVAL_NS) {
                        flushAll()
                        lastFlush = System.nanoTime()
                    }
                }
            } catch (e: IOException) {
                fail(e)
            } catch (e: IllegalArgumentException) {
                fail(e) // the JPEG encoder rejects its input
            }
        }

    private fun fail(e: Throwable) {
        error = e
        queue.cancel()
    }

    /** Images before the CSV: a CSV row on disk then always has its images. */
    private fun flushAll() {
        depthOut.flush()
        confOut.flush()
        csvOut.flush()
    }

    /** Queues a frame for writing. Never blocks; returns false if the frame was dropped. */
    fun offer(frame: FrameRecord): Boolean {
        // A frame of another size would corrupt the files.
        val fits = frame.depth.size == meta.depthWidth * meta.depthHeight * DEPTH_BYTES
        val ok = fits && error == null && queue.trySend(frame).isSuccess
        if (ok) coverage.frame(System.nanoTime(), marked = frame.dough != null) else dropped.incrementAndGet()
        return ok
    }

    /**
     * Stops accepting frames, writes everything queued, and makes the files visible.
     * [details] replaces those given at the start (they may have been edited since).
     * Check [error] afterwards: the files are kept and made visible even if writing failed.
     */
    suspend fun finish(details: ScanDetails = meta.details) {
        coverage.stop(System.nanoTime())
        queue.close()
        drainJob.join()
        withContext(Dispatchers.IO) {
            if (error == null) {
                listOf(depthOut, confOut, csvOut).forEach { attempt { it.close() } }
            } else {
                // Not through the buffers: they would write a partly written block again.
                opened.raw.forEach { attempt { it.close() } }
            }
            // A file of its own: rewriting the first one would empty it, and lose it if this fails.
            if (error == null) {
                attempt {
                    val file = opened.create(RecordingFormat.META, JSON)
                    writeMeta(
                        file,
                        meta.copy(details = details, frameCount = written.get(), droppedFrames = dropped.get()),
                    )
                }
            }
            opened.files.forEach { attempt { it.publish() } }
        }
    }

    /** Runs [step]; a failure is noted in [error] but doesn't stop the steps after it. */
    private fun attempt(step: () -> Unit) {
        try {
            step()
        } catch (e: IOException) {
            if (error == null) error = e
        }
    }

    private fun writeMeta(
        file: RecordingFile,
        m: RecordingMeta,
    ) {
        file.open().use { it.write(RecordingFormat.metaJson(m).toByteArray()) }
    }

    private fun writeSnapshot(
        index: Int,
        snap: Snapshot,
    ) {
        opened.create(RecordingFormat.snapshotName(index), "image/jpeg").open().use { out ->
            YuvImage(snap.nv21(), ImageFormat.NV21, snap.width, snap.height, null)
                .compressToJpeg(Rect(0, 0, snap.width, snap.height), JPEG_QUALITY, out)
        }
    }

    /** The recording's files. If one can't be created, the ones before it are removed again. */
    private class Opened(
        private val store: RecordingFiles,
    ) {
        val files = mutableListOf<RecordingFile>()
        val raw = mutableListOf<OutputStream>()
        val depth: OutputStream
        val confidence: OutputStream
        val csv: OutputStream
        val metaStart: RecordingFile

        init {
            try {
                depth = stream(RecordingFormat.DEPTH, "application/octet-stream")
                confidence = stream(RecordingFormat.CONFIDENCE, "application/octet-stream")
                csv = stream(RecordingFormat.FRAMES, "text/csv")
                metaStart = create(RecordingFormat.META_START, JSON)
            } catch (e: IOException) {
                raw.forEach { out -> cleanUp(e) { out.close() } }
                files.forEach { file -> cleanUp(e) { file.delete() } }
                throw e
            }
        }

        fun create(
            file: String,
            mime: String,
        ): RecordingFile = store.create(file, mime).also { files += it }

        private fun stream(
            file: String,
            mime: String,
        ): OutputStream {
            val out = create(file, mime).open().also { raw += it }
            return BufferedOutputStream(out, STREAM_BUFFER_BYTES)
        }

        private fun cleanUp(
            cause: IOException,
            step: () -> Unit,
        ) {
            try {
                step()
            } catch (e: IOException) {
                cause.addSuppressed(e)
            }
        }
    }

    companion object {
        /** ~2 s of frames at 30 fps; at ~150 kB per frame that is ~9 MB of RAM at most. */
        private const val QUEUE_FRAMES = 64
        private const val STREAM_BUFFER_BYTES = 1 shl 20
        private const val JPEG_QUALITY = 85
        private const val JSON = "application/json"
        private const val DEPTH_BYTES = 2
        private const val FLUSH_INTERVAL_NS = 1_000_000_000L

        /** Creates the files and starts the background writer. Call off the main thread. */
        @Throws(IOException::class)
        fun start(
            files: RecordingFiles,
            meta: RecordingMeta,
            scope: CoroutineScope,
        ): RecordingWriter = RecordingWriter(Opened(files), meta, scope)
    }
}
