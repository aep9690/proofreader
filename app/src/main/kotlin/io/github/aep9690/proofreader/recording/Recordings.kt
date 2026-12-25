package io.github.aep9690.proofreader.recording

import android.content.ContentResolver
import android.content.ContentUris
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import java.io.IOException

/** A saved recording folder under `Download/Proofreader/`. */
data class RecordingSummary(
    val name: String,
    val bytes: Long,
    val files: List<Uri>,
)

/**
 * Lists and deletes this app's recordings. Blocking: call from a background dispatcher.
 * Failures are [IOException]s.
 */
class Recordings(
    private val resolver: ContentResolver,
) {
    fun list(): List<RecordingSummary> = mediaStore { query() }

    private fun query(): List<RecordingSummary> {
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
                arrayOf("${MediaStoreFiles.ROOT}/%"),
                "${MediaStore.MediaColumns.DATE_ADDED} DESC",
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val pathCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
                val sizeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                while (c.moveToNext()) {
                    val folder =
                        c
                            .getString(pathCol)
                            .removePrefix("${MediaStoreFiles.ROOT}/")
                            .trimEnd('/')
                    val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(idCol))
                    val (size, uris) = byFolder.getOrPut(folder) { 0L to mutableListOf() }
                    uris += uri
                    byFolder[folder] = (size + c.getLong(sizeCol)) to uris
                }
            }
        return byFolder.map { (name, v) -> RecordingSummary(name, v.first, v.second) }
    }

    /**
     * Publishes files left pending by a recording the app never finished (it crashed or was
     * killed). Android would otherwise delete them after about a week. Call before the first
     * recording of a process: a running recording's files are pending too. Returns whether there
     * were any.
     */
    fun recoverUnfinished(): Boolean {
        val query =
            Bundle().apply {
                putString(
                    ContentResolver.QUERY_ARG_SQL_SELECTION,
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND ${MediaStore.MediaColumns.IS_PENDING} = 1",
                )
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf("${MediaStoreFiles.ROOT}/%"))
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            }
        val pending =
            mediaStore {
                resolver
                    .query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.MediaColumns._ID), query, null)
                    ?.use { c ->
                        buildList {
                            while (c.moveToNext()) {
                                add(ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)))
                            }
                        }
                    }
            }
        var failure: IOException? = null
        for (uri in pending.orEmpty()) {
            // One file that can't be published doesn't hold up the others.
            try {
                MediaStoreFile(resolver, uri).publish()
            } catch (e: IOException) {
                failure = failure ?: e
            }
        }
        failure?.let { throw it }
        return !pending.isNullOrEmpty()
    }

    fun delete(recording: RecordingSummary) {
        recording.files.forEach { MediaStoreFile(resolver, it).delete() }
    }
}
