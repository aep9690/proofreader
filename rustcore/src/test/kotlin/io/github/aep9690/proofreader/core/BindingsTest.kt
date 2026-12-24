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
        // Heights are f32: 0.02f is 0.0199999996, so allow single-precision rounding.
        assertEquals(200e-6, est.volumeM3, 200e-6 * 1e-6)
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

    @Test
    fun centerDistanceReadsLittleEndianDepth() {
        val pixel310mm = byteArrayOf(0x36, 0x01)
        assertEquals(310.toUShort(), centerDistanceMm(pixel310mm, 1u))
        assertEquals(null, centerDistanceMm(byteArrayOf(0, 0), 1u))
        assertThrows(MeasureException.InvalidImageShape::class.java) { centerDistanceMm(byteArrayOf(1), 1u) }
    }

    @Test
    fun tapBecomesAWorldPoint() {
        val pixel310mm = byteArrayOf(0x36, 0x01)
        val depth = ByteArray(2 * 16 * 9) { pixel310mm[it % 2] }
        val camera = TextureCamera(800f, 800f, 639.5f, 359.5f, 1280u, 720u, listOf(0f, 1f, 0f), listOf(0f, 0f, 0f, 1f))
        val p = checkNotNull(pixelToWorld(depth, 16u, 0.5f, 0.5f, camera))
        assertEquals(-0.31f, p.z, 1e-6f)
        assertEquals(1f, p.y, 0.02f)
        assertEquals(null, pixelToWorld(ByteArray(depth.size), 16u, 0.5f, 0.5f, camera))
    }

    @Test
    fun trackingJump() {
        assertTrue(isTrackingJump(1f, 1f))
        assertTrue(!isTrackingJump(0.01f, 0.03f))
    }
}
