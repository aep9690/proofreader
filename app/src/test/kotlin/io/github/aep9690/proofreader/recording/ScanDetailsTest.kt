package io.github.aep9690.proofreader.recording

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScanDetailsTest {
    @Test
    fun weightAcceptsPlainNumbers() {
        assertEquals(1080.0, checkNotNull(ScanInput.weightG(" 1080 ")), 0.0)
        assertEquals(812.5, checkNotNull(ScanInput.weightG("812,5")), 0.0)
        for (bad in listOf("", "abc", "0", "1,080", "-5", "50000", "NaN")) assertNull(bad, ScanInput.weightG(bad))
    }

    @Test
    fun temperatureIsConvertedToCelsius() {
        assertEquals(25.0, checkNotNull(ScanInput.fahrenheitToC("77")), 1e-9)
        for (bad in listOf("", "7", "770")) assertNull(bad, ScanInput.fahrenheitToC(bad))
    }

    @Test
    fun scanTypeIdsAreStable() {
        assertEquals(
            listOf("empty_bowl", "start_of_rise", "rising", "end_of_rise", "other"),
            ScanType.entries.map { it.id },
        )
    }
}
