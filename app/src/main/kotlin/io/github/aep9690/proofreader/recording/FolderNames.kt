package io.github.aep9690.proofreader.recording

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Folder names from the time, each given only once: files of two recordings must not mix. */
internal class FolderNames {
    private val used = mutableSetOf<String>()

    fun next(
        prefix: String,
        now: LocalDateTime,
    ): String {
        val name = "$prefix-" + now.format(FORMAT)
        var free = name
        var number = 2
        while (!used.add(free)) free = "$name-${number++}"
        return free
    }

    private companion object {
        val FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)
    }
}
