package io.github.aep9690.proofreader.ui

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import io.github.aep9690.proofreader.recording.ScanType
import io.github.aep9690.proofreader.recording.Temperatures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Instant

class ScanFormTest {
    private val form =
        ScanForm().apply {
            weight.setTextAndPlaceCursorAtEnd("1090")
            ambientF.setTextAndPlaceCursorAtEnd("50")
            bowlF.setTextAndPlaceCursorAtEnd("68")
            doughF.setTextAndPlaceCursorAtEnd("77")
            notes.setTextAndPlaceCursorAtEnd("poke test")
        }

    @Test
    fun eachFieldIsSavedInItsPlace() {
        val measured = Temperatures(ambientC = 10.0, bowlC = 20.0, doughC = 25.0)
        assertEquals(measured, form.details(ScanType.RISING).temperatures)
        val mark = form.readyMark(Instant.EPOCH)
        assertEquals(measured, mark.temperatures)
        assertEquals("1970-01-01T00:00:00Z", mark.readyAt)
        assertEquals("poke test", mark.notes)
        assertNull(mark.experiment)
        form.experiment = Experiment.FULL_RISE
        assertEquals("full_rise", form.readyMark(Instant.EPOCH).experiment)
        assertEquals("full_rise", form.details(ScanType.RISING).experiment)
        assertEquals(1090.0, checkNotNull(mark.doughWeightG), 0.0)
    }

    @Test
    fun emptyBowlHasNoDough() {
        val details = form.details(ScanType.EMPTY_BOWL)
        assertNull(details.doughWeightG)
        assertEquals(Temperatures(ambientC = 10.0, bowlC = 20.0), details.temperatures)
    }

    @Test
    fun clearingKeepsTheWeightAndWhatCouldNotBeSaved() {
        assertTrue(form.numbersValid)
        form.bowlF.setTextAndPlaceCursorAtEnd("20")
        assertFalse(form.numbersValid)
        form.clearMomentary()
        val left = listOf(form.weight, form.ambientF, form.bowlF, form.doughF, form.notes)
        assertEquals(listOf("1090", "", "20", "", ""), left.map { it.text.toString() })
    }

    @Test
    fun recordingNeedsATypeAndValidNumbers() {
        assertFalse(form.canRecord)
        form.scanType = ScanType.RISING
        assertTrue(form.canRecord)
        form.doughF.setTextAndPlaceCursorAtEnd("7")
        assertFalse(form.canRecord)
    }

    @Test
    fun puttingBackKeepsWhatWasTypedSince() {
        val putBack = form.takeMomentary()
        assertEquals("", form.doughF.text.toString())
        form.notes.setTextAndPlaceCursorAtEnd("newer")
        assertTrue(putBack())
        assertEquals("newer", form.notes.text.toString())
        assertEquals("77", form.doughF.text.toString())
    }

    @Test
    fun nothingIsLostIfNothingWasTaken() {
        form.clearMomentary()
        form.bowlF.setTextAndPlaceCursorAtEnd("20") // invalid, so it stays
        val putBack = form.takeMomentary()
        form.turns.start()
        assertTrue(putBack())
        assertEquals("20", form.bowlF.text.toString())
    }

    @Test
    fun saysToTypeAgainOnlyWhatWasLost() {
        val full = IOException("disk full")
        assertEquals("Could not save: disk full", saveProblem("Could not save", full, lost = false))
        assertEquals(
            "Could not save: disk full. Type the notes and temperatures again.",
            saveProblem("Could not save", full, lost = true),
        )
    }

    @Test
    fun nothingIsPutBackIntoARunningRecording() {
        val putBack = form.takeMomentary()
        form.turns.start()
        assertFalse(putBack())
        assertEquals("", form.notes.text.toString())
        assertEquals("", form.doughF.text.toString())
    }
}
