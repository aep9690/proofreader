package io.github.aep9690.proofreader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreStatusTest {
    @Test
    fun missingNativeLibraryIsReportedNotThrown() {
        // JVM unit tests have no Android .so, so loading must fail gracefully.
        val status = runBlocking { loadCore(Dispatchers.Unconfined) }
        assertTrue("expected Failed, got $status", status is CoreStatus.Failed)
    }
}
