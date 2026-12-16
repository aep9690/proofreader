package io.github.aep9690.proofreader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Black = Color(0xFF000000)
private val White = Color(0xFFFFFFFF)
private val Accent = Color(0xFFFF5A1F)
private val Secondary = Color(0xFFA3A3A3)

/** Placeholder home screen: proves the app starts and the Rust core loads. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val status by produceState<CoreStatus>(CoreStatus.Loading) { value = loadCore() }
            // Tells Android (and the startup benchmark) when the screen is fully usable.
            ReportDrawnWhen { status != CoreStatus.Loading }
            HomeScreen(status)
        }
    }
}

@Composable
internal fun HomeScreen(
    status: CoreStatus,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxSize()
            .background(Black)
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 40.dp),
    ) {
        BasicText(stringResource(R.string.app_name), style = TextStyle(color = White, fontSize = 28.sp))
        val (text, color) =
            when (status) {
                CoreStatus.Loading -> stringResource(R.string.core_loading) to Secondary
                is CoreStatus.Ready -> stringResource(R.string.core_ready, status.version) to Accent
                is CoreStatus.Failed -> stringResource(R.string.core_failed, status.message) to Accent
            }
        BasicText(text, Modifier.padding(top = 16.dp), style = TextStyle(color = color, fontSize = 16.sp))
    }
}

@Preview
@Composable
private fun HomeScreenPreview() {
    HomeScreen(CoreStatus.Ready("0.1.0"))
}
