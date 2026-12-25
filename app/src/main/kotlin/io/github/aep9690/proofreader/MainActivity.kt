package io.github.aep9690.proofreader

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import io.github.aep9690.proofreader.ui.SpikeScreen

/** Single activity. For now it hosts the depth-recording feasibility spike. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // White status bar icons, because the screens are always black. When they follow light and
        // dark, call this again on each switch: the activity isn't restarted for it.
        val bars = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        super.onCreate(savedInstanceState)
        setContent {
            val core by produceState<CoreStatus>(CoreStatus.Loading) { value = loadCore() }
            // Tells Android (and the startup benchmark) when the screen is fully usable.
            ReportDrawnWhen { core != CoreStatus.Loading }
            SpikeScreen(core)
        }
    }
}
