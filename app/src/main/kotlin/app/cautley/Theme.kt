package app.cautley

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

@Immutable
data class Palette(val ground: Color, val ink: Color, val text: Color, val dark: Boolean)

/** The wallpaper picks the hue; lightness and strength are ours, so it never goes muddy. */
@Composable
fun palette(): Palette = palette(colorResource(android.R.color.system_accent1_500), isSystemInDarkTheme())

fun palette(accent: Color, dark: Boolean): Palette {
    val lab = accent.convert(ColorSpaces.Oklab)
    val colourful = hypot(lab.green, lab.blue) > .02f
    val hue = clean((atan2(lab.blue, lab.green) * 180 / PI.toFloat() + 360) % 360)
    // Warm colours only stay clean if they are bright and their greys are plain. Teals need a little light too.
    val warmth = (1 - abs(hue - 38) / 40).coerceAtLeast(0f)
    val coolness = (1 - abs(hue - 185) / 50).coerceAtLeast(0f)
    val ink = when {
        colourful -> vivid(if (dark) .68f + warmth * .04f else .52f + warmth * .15f + coolness * .08f, hue)
        dark -> Color(0xFFE8E8EA)
        else -> Color(0xFF151517)
    }
    fun grey(lightness: Float, chroma: Float) = oklch(lightness, if (colourful) chroma * (1 - warmth) else 0f, hue)
    return if (dark) Palette(grey(.15f, .014f), ink, grey(.94f, .012f), true)
    else Palette(grey(.968f, .006f), ink, grey(.2f, .04f), false)
}

/** Between orange and green every deep colour is some kind of brown, so step round them. */
private fun clean(hue: Float) = when (hue) {
    in 38f..95f -> 38f
    in 95f..145f -> 145f
    else -> hue
}

/** The strongest colour of this lightness and hue that a screen can show, up to a limit. */
private fun vivid(lightness: Float, hue: Float): Color {
    var chroma = .24f
    while (chroma > .02f && !shows(lightness, chroma, hue)) chroma -= .005f
    return oklch(lightness, chroma, hue)
}

private fun oklch(l: Float, c: Float, hue: Float): Color {
    val h = hue * PI.toFloat() / 180
    return Color(l, c * cos(h), c * sin(h), 1f, ColorSpaces.Oklab).convert(ColorSpaces.Srgb)
}

private fun shows(lightness: Float, c: Float, hue: Float): Boolean {
    val h = hue * PI.toFloat() / 180
    val a = c * cos(h)
    val b = c * sin(h)
    fun cube(x: Float) = x * x * x
    val l = cube(lightness + .3963378f * a + .2158038f * b)
    val m = cube(lightness - .1055613f * a - .0638542f * b)
    val s = cube(lightness - .0894842f * a - 1.2914855f * b)
    return listOf(
        4.0767417f * l - 3.3077116f * m + .2309699f * s,
        -1.268438f * l + 2.6097574f * m - .3413194f * s,
        -.0041961f * l - .7034186f * m + 1.7076147f * s,
    ).all { it in -.001f..1.001f }
}

val Digits = FontFamily(
    Font(R.font.familjen, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
)

private val Text = FontFamily(Font(R.font.geist, variationSettings = FontVariation.Settings(FontVariation.weight(380))))

val Name = TextStyle(fontFamily = Text, fontSize = 24.sp, letterSpacing = (-.03).em)
