package io.github.aep9690.proofreader.recording

import android.content.ContentResolver
import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore

/** A saved recording folder under `Download/Proofreader/`. */
data class RecordingSummary(
    val name: String,
    val bytes: Long,
    val files: List<Uri>,
)

/** Lists and deletes this app's recordings. Blocking: call from a background dispatcher. */
class Recordings(
    private val resolver: ContentResolver,
) {
    fun list(): List<RecordingSummary> {
        val projection =
            arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.SIZE,
            )
        val byFolder = linkedMapOf<String, Pair<Long, MutableList<Uri>>>()
        resolver
            .query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf("${RecordingWriter.ROOT}/%"),
                "${MediaStore.MediaColumns.DATE_ADDED} DESC",
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val pathCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
                val sizeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                while (c.moveToNext()) {
                    val folder =
                        c
                            .getString(pathCol)
                            .removePrefix("${RecordingWriter.ROOT}/")
                            .trimEnd('/')
                    val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(idCol))
                    val (size, uris) = byFolder.getOrPut(folder) { 0L to mutableListOf() }
                    uris += uri
                    byFolder[folder] = (size + c.getLong(sizeCol)) to uris
                }
            }
        return byFolder.map { (name, v) -> RecordingSummary(name, v.first, v.second) }
    }

    fun delete(recording: RecordingSummary) {
        recording.files.forEach { resolver.delete(it, null, null) }
    }
}
