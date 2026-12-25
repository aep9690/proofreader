package io.github.aep9690.proofreader.recording

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import java.io.IOException
import java.io.OutputStream

/** Creates a recording's files. Every failure is an [IOException]. */
interface RecordingFiles {
    fun create(
        file: String,
        mime: String,
    ): RecordingFile
}

/** One file of a recording, hidden from other apps until it is published. */
interface RecordingFile {
    /** Opens the file for writing and empties it. */
    fun open(): OutputStream

    fun publish()

    fun delete()
}

/** Writes a small file in one go; if that fails, nothing is left behind. */
fun RecordingFiles.writeWhole(
    file: String,
    mime: String,
    text: String,
) {
    val out = create(file, mime)
    try {
        out.open().use { it.write(text.toByteArray()) }
        out.publish()
    } catch (e: IOException) {
        try {
            out.delete()
        } catch (again: IOException) {
            e.addSuppressed(again)
        }
        throw e
    }
}

/** Publishes every file it can, then throws the first failure if there was one. */
internal fun publishAll(files: List<RecordingFile>) {
    var failure: IOException? = null
    for (file in files) {
        try {
            file.publish()
        } catch (e: IOException) {
            failure = failure ?: e
        }
    }
    failure?.let { throw it }
}

/** Files in `Download/Proofreader/<folder>/`, through MediaStore. */
class MediaStoreFiles(
    private val resolver: ContentResolver,
    private val folder: String,
) : RecordingFiles {
    override fun create(
        file: String,
        mime: String,
    ): RecordingFile {
        val values =
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$ROOT/$folder/")
                // Hidden from other apps until published, so nobody reads a half-written file.
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        val uri =
            mediaStore { resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) }
                ?: throw IOException("MediaStore refused to create $file")
        return MediaStoreFile(resolver, uri)
    }

    companion object {
        const val ROOT = "Download/Proofreader"
    }
}

class MediaStoreFile(
    private val resolver: ContentResolver,
    private val uri: Uri,
) : RecordingFile {
    override fun open(): OutputStream =
        mediaStore { resolver.openOutputStream(uri, "wt") } ?: throw IOException("cannot open $uri")

    /** Makes the file visible to other apps, and exempt from Android's clean-up of pending files. */
    override fun publish() {
        val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        mediaStore { resolver.update(uri, done, null, null) }
    }

    override fun delete() {
        mediaStore { resolver.delete(uri, null, null) }
    }
}

/**
 * Runs a MediaStore call and turns its failures into [IOException]. MediaStore reports them as
 * various RuntimeExceptions: SQLiteFullException when storage is full, IllegalStateException when
 * the volume is gone, SecurityException, and so on.
 */
@Suppress("TooGenericExceptionCaught") // no narrower common type
internal fun <T> mediaStore(call: () -> T): T =
    try {
        call()
    } catch (e: RuntimeException) {
        throw IOException("Storage error: ${e.message ?: e.javaClass.simpleName}", e)
    }
