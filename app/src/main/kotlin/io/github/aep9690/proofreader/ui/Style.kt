package io.github.aep9690.proofreader.ui

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.github.aep9690.proofreader.R

/** Text styles of the design (design/DESIGN.md, "Visual design"). */
internal object Style {
    val title = text(size = 28, line = 34, weight = FontWeight.Medium)
    val section = text(size = 13, line = 18, weight = FontWeight.Medium).copy(color = Accent)
    val body = text(size = 16, line = 22)
    val small = text(size = 13, line = 18).copy(color = Secondary)
    val button = text(size = 18, line = 24, weight = FontWeight.Bold)

    private fun text(
        size: Int,
        line: Int,
        weight: FontWeight = FontWeight.Normal,
    ) = TextStyle(
        color = White,
        fontSize = size.sp,
        lineHeight = line.sp,
        fontWeight = weight,
        fontFamily = spaceGrotesk,
    )
}

private val spaceGrotesk = FontFamily(listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.Bold).map(::grotesk))

@OptIn(ExperimentalTextApi::class) // choosing the weight of a variable font
private fun grotesk(weight: FontWeight) =
    Font(
        R.font.space_grotesk,
        weight,
        variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
    )
