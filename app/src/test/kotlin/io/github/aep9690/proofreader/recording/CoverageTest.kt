package io.github.aep9690.proofreader.recording

import org.junit.Assert.assertEquals
import org.junit.Test

class CoverageTest {
    /** The longest gap with frames at these times, for a recording from 100 s to 130 s. */
    private fun gap(vararg frames: Int): Double {
        val coverage = Coverage(100 * NS_PER_S)
        frames.forEach { coverage.frame(it * NS_PER_S, marked = false) }
        coverage.stop(130 * NS_PER_S)
        return coverage.longestGapS
    }

    @Test
    fun gapsCountFromStartToStop() {
        assertEquals(12.0, gap(105, 117, 125), 0.0)
        assertEquals(20.0, gap(120, 125), 0.0)
        assertEquals(24.0, gap(101, 106), 0.0)
        assertEquals(30.0, gap(), 0.0)
    }

    @Test
    fun countsMarkedFrames() {
        val coverage = Coverage(0)
        listOf(true, false, true).forEach { coverage.frame(1, it) }
        assertEquals(2, coverage.markedFrames)
    }

    private companion object {
        const val NS_PER_S = 1_000_000_000L
    }
}
