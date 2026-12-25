package io.github.aep9690.proofreader.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Whether the app is recording, and which start it belongs to. A recording's files are created
 * in the background, so they can arrive after Stop, or even after the next Record. Main thread only.
 */
internal class RecordingTurns {
    var recording by mutableStateOf(false)
        private set
    private var latest = 0

    /** Record was tapped. Returns the number of this turn. */
    fun start(): Int {
        recording = true
        return ++latest
    }

    fun stop() {
        recording = false
    }

    /** The files of [turn] couldn't be created. */
    fun failed(turn: Int) {
        if (turn == latest) recording = false
    }

    /** Whether files created for [turn] are still wanted. */
    fun isRunning(turn: Int): Boolean = recording && turn == latest
}
