package io.github.aep9690.proofreader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Calls the real Rust library (built for this computer) through the generated Kotlin bindings. */
class BindingsTest {
    @Test
    fun coreVersionIsReported() {
        assertTrue(coreVersion().matches(Regex("""\d+\.\d+\.\d+""")))
    }

    @Test
    fun flatSlabVolume() {
        val est = volumeBetween(List(100) { 0.02f }, List(100) { 0f }, 1e-4)
        assertEquals(200e-6, est.volumeM3, 1e-12)
        assertEquals(1.0, est.coverage, 0.0)
    }

    @Test
    fun rustErrorsBecomeKotlinExceptions() {
        assertThrows(MeasureException.NoValidCells::class.java) {
            volumeBetween(listOf(Float.NaN), listOf(0f), 1.0)
        }
        assertThrows(MeasureException.LengthMismatch::class.java) {
            volumeBetween(listOf(0f), listOf(0f, 0f), 1.0)
        }
    }

    @Test
    fun percentRise() {
        assertEquals(100.0, percentRise(1.5e-3, 3e-3), 1e-9)
    }
}
