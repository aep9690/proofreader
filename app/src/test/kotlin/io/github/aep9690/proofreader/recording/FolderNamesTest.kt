package io.github.aep9690.proofreader.recording

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class FolderNamesTest {
    private val now = LocalDateTime.of(2026, 12, 24, 15, 0, 1)

    @Test
    fun namesWithinOneSecondDiffer() {
        val names = FolderNames()
        assertEquals("rec-20261224-150001", names.next("rec", now))
        assertEquals("rec-20261224-150001-2", names.next("rec", now.plusNanos(1)))
        assertEquals("ready-20261224-150001", names.next("ready", now))
        assertEquals("rec-20261224-150001-3", names.next("rec", now))
        assertEquals("rec-20261224-150002", names.next("rec", now.plusSeconds(1)))
    }
}
