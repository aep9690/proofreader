package io.github.aep9690.proofreader.recording

import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.net.Uri
import android.provider.MediaStore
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
    private val resolver: ContentResolver,
    val name: String,
    private val meta: RecordingMeta,
    scope: CoroutineScope,
) {
    private val queue = Channel<FrameRecord>(capacity = QUEUE_FRAMES)
    private val uris = mutableListOf<Uri>()
    private val written = AtomicInteger(0)
    private val dropped = AtomicInteger(0)

    @Volatile var error: Throwable? = null
        private set

    /** The details given at the start. */
    val startDetails: ScanDetails get() = meta.details

    val framesWritten: Int get() = written.get()
    val framesDropped: Int get() = dropped.get()

    private val depthOut = open(RecordingFormat.DEPTH, "application/octet-stream")
    private val confOut = open(RecordingFormat.CONFIDENCE, "application/octet-stream")
    private val csvOut = open(RecordingFormat.FRAMES, "text/csv")
    private val metaUri = insert(RecordingFormat.META, "application/json")

    private val drainJob: Job =
        scope.launch(Dispatchers.IO) {
            try {
                writeMeta(meta)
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
            } catch (e: IllegalStateException) {
                fail(e) // MediaStore refuses an operation, e.g. its volume is gone
            } catch (e: IllegalArgumentException) {
                fail(e) // MediaStore or the JPEG encoder rejects its input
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
        if (!ok) dropped.incrementAndGet()
        return ok
    }

    /**
     * Stops accepting frames, writes everything queued, and makes the files visible.
     * [details] replaces those given at the start (they may have been edited since).
     * Check [error] afterwards: the files are kept and made visible even if writing failed.
     */
    suspend fun finish(details: ScanDetails = meta.details) {
        queue.close()
        drainJob.join()
        withContext(Dispatchers.IO) {
            listOf(depthOut, confOut, csvOut).forEach { closeQuietly(it) }
            try {
                writeMeta(meta.copy(details = details, frameCount = written.get(), droppedFrames = dropped.get()))
            } catch (e: IOException) {
                if (error == null) error = e
            } finally {
                uris.forEach { publish(resolver, it) }
            }
        }
    }

    private fun writeMeta(m: RecordingMeta) {
        resolver.openOutputStream(metaUri, "wt")?.use { it.write(RecordingFormat.metaJson(m).toByteArray()) }
            ?: throw IOException("cannot open meta.json")
    }

    private fun writeSnapshot(
        index: Int,
        snap: Snapshot,
    ) {
        val uri = insert(RecordingFormat.snapshotName(index), "image/jpeg")
        resolver.openOutputStream(uri, "w")?.use { out ->
            YuvImage(snap.nv21(), ImageFormat.NV21, snap.width, snap.height, null)
                .compressToJpeg(Rect(0, 0, snap.width, snap.height), JPEG_QUALITY, out)
        } ?: throw IOException("cannot open snapshot $index")
    }

    private fun insert(
        file: String,
        mime: String,
    ): Uri {
        val values =
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$ROOT/$name/")
                // Hidden from other apps until finish() so nobody reads a half-written file.
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        val uri =
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("MediaStore refused to create $file")
        uris += uri
        return uri
    }

    private fun open(
        file: String,
        mime: String,
    ): OutputStream {
        val uri = insert(file, mime)
        val raw = resolver.openOutputStream(uri, "w") ?: throw IOException("cannot open $file")
        return BufferedOutputStream(raw, STREAM_BUFFER_BYTES)
    }

    private fun closeQuietly(out: OutputStream) {
        try {
            out.close()
        } catch (e: IOException) {
            if (error == null) error = e
        }
    }

    companion object {
        const val ROOT = "Download/Proofreader"

        /** ~2 s of frames at 30 fps; at ~150 kB per frame that is ~9 MB of RAM at most. */
        private const val QUEUE_FRAMES = 64
        private const val STREAM_BUFFER_BYTES = 1 shl 20
        private const val JPEG_QUALITY = 85
        private const val DEPTH_BYTES = 2
        private const val FLUSH_INTERVAL_NS = 1_000_000_000L

        /** Makes a finished file visible to other apps (and exempt from pending-file cleanup). */
        internal fun publish(
            resolver: ContentResolver,
            uri: Uri,
        ) {
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        }

        /** Creates the files and starts the background writer. Call off the main thread. */
        fun start(
            resolver: ContentResolver,
            name: String,
            meta: RecordingMeta,
            scope: CoroutineScope,
        ): RecordingWriter = RecordingWriter(resolver, name, meta, scope)
    }
}
