package app.cautley

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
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
import kotlin.math.min
import kotlin.math.sin

@Immutable
data class Palette(
    val ground: Color, val ink: Color, val text: Color, val dark: Boolean, val photo: Boolean = false,
    /** What each of the clock's four figures is painted with, when they are not all alike. */
    val inks: List<Color> = emptyList(),
    val work: Wear = Wear(ink, text, ground),
) {
    val quiet get() = text.copy(alpha = .6f)
    val faint get() = text.copy(alpha = .16f)
    /** What small words need round them to be read, whatever they stand on. */
    val halo get() = (if (!photo) ground else if (dark) Color.Black else Color.White).copy(alpha = .75f)

    fun towards(other: Palette, t: Float) = when {
        t <= 0f || this == other -> this
        t >= 1f -> other
        else -> Palette(lerp(ground, other.ground, t), lerp(ink, other.ink, t), lerp(text, other.text, t), if (t < .5f) dark else other.dark, photo, if (inks == other.inks) inks else List(4) { lerp(ink(it), other.ink(it), t) }, work.towards(other.work, t))
    }

    /** What the figure at [i] of the clock is painted with. */
    fun ink(i: Int) = inks.getOrElse(i) { ink }
}

/** The one colour of everything at work: on the page, as the plate of an icon, and as the [sign] on that plate. */
@Immutable
data class Wear(val ink: Color, val plate: Color, val sign: Color) {
    fun towards(other: Wear, t: Float) = if (this == other) this else Wear(lerp(ink, other.ink, t), lerp(plate, other.plate, t), lerp(sign, other.sign, t))
}

/** [palette], but when it changes, everything painted with this turns from the one into the other. */
@Composable
fun turning(palette: Palette): () -> Palette {
    val turn = remember { Animatable(1f) }
    val ends = remember { arrayOf(palette, palette) }
    LaunchedEffect(palette) {
        if (ends[1] == palette) return@LaunchedEffect
        ends[0] = ends[0].towards(ends[1], turn.value)
        turn.snapTo(0f)
        ends[1] = palette
        turn.animateTo(1f, spring(1f, 500f))
    }
    return { ends[0].towards(ends[1], turn.value) }
}

/**
 * What stands on the wallpaper has to be clear of it, which [high] up may take other colours than below. A [page] is as light or dark as the phone.
 * The [list] is dark on a dark wallpaper as well: under enough light for dark words there would be nothing left of it.
 */
class Colours(val home: Palette, val high: Palette, val list: Palette, val page: Palette) {
    fun at(paged: Float) = home.towards(list, paged)
}

/** The wallpaper picks the hue, unless the person does; lightness and strength are ours, so it never goes muddy. */
@Composable
fun colours(picture: Picture?, choices: Choices, dusk: Boolean = false): Colours {
    val night = isSystemInDarkTheme()
    val context = LocalContext.current
    // The phone's own colours change with its settings.
    return remember(picture, night, choices.tint, choices.fill, choices.hue, choices.face, dusk, LocalConfiguration.current) { choices.colours(context, picture, night, choices.tint, dusk) }
}

/** Whether the wallpaper is only seen through the clock. */
fun Choices.window(picture: Picture?) = fill == Fill.Window && picture?.sharp != null

/** Whether it makes way for plain ground. */
fun Choices.bare(picture: Picture?) = tint == Tint.Block || window(picture)

/** What everything would look like with this [tint]. At [dusk] any photo is dark. */
fun Choices.colours(context: Context, picture: Picture?, night: Boolean, tint: Tint, dusk: Boolean = false): Colours {
    val first = picture?.accent ?: Color(context.getColor(android.R.color.system_accent1_500))
    val second = picture?.second ?: second(first, listOf(Color(context.getColor(android.R.color.system_accent3_500))), night, photo = false)
    val base = when (tint) {
        Tint.Second -> second
        Tint.Hue -> oklch(.6f, .15f, hue)
        Tint.Plain -> Color.Gray
        else -> first
    }
    val inks = when (tint) {
        Tint.Two -> listOf(first, first, second, second)
        Tint.Four -> FOUR
        else -> emptyList()
    }
    val through = window(picture)
    val work = second(base, listOf(second, first), night, photo = false)
    fun Palette.working() = copy(work = Wear(palette(work, dark).ink, palette(work, dark, photo = true).ink, palette(work, !dark, photo = true).ink))
    // What is seen through the clock has to stand out from the ground around it.
    val ground = if (through) !(if (face == Face.Corner) picture!!.high else picture!!.dark) else night
    fun on(dark: Boolean): Palette {
        fun of(colour: Color) = when {
            tint == Tint.Block -> block(colour, ground, night)
            through -> paper(colour, ground, night)
            else -> palette(colour, dark, photo = picture != null)
        }
        return of(base).copy(inks = inks.map { of(it).ink }).working()
    }
    return Colours(on(dusk || picture?.dark ?: night), on(dusk || picture?.high ?: night), palette(base, night || (dusk || picture?.dark == true) && !bare(picture)).working(), palette(base, night).working())
}

private val FOUR = listOf(263f, 330f, 20f, 200f).map { oklch(.6f, .15f, it) }

/** A breath of the colour round a photo. */
private fun paper(accent: Color, dark: Boolean, night: Boolean): Palette {
    val lab = Lab(accent.toArgb())
    val most = lab.strength
    val hue = warm(lab.hue, dark)
    return if (dark) Palette(vivid(.25f, hue, .06f * most), vivid(.86f, hue, .1f * most), vivid(.96f, hue, .02f * most), true)
    else Palette(vivid(if (night) .74f else .93f, hue, .05f * most), vivid(.38f, deep(hue), .19f * most), vivid(.22f, hue, .05f * most), false)
}

/** Deep orange is brown, so in the dark warm ground is red. */
private fun warm(hue: Float, dark: Boolean) = if (dark && hue in 20f..95f) 22f else clean(hue)

/** Coloured ground with ink of the same colour. */
private fun block(accent: Color, dark: Boolean, night: Boolean): Palette {
    val lab = Lab(accent.toArgb())
    val most = lab.strength
    val hue = warm(lab.hue, dark)
    return if (dark) Palette(vivid(.5f, hue, .2f * most), vivid(.9f, hue, .07f * most), vivid(.97f, hue, .02f * most), true)
    else Palette(vivid(if (night) .74f else .82f, hue, .12f * most), vivid(.36f, deep(hue), .18f * most), vivid(.22f, hue, .05f * most), false)
}

fun palette(accent: Color, dark: Boolean, photo: Boolean = false): Palette {
    val lab = Lab(accent.toArgb())
    val strength = lab.strength
    val colourful = strength > 0
    val hue = clean(lab.hue)
    // Warm colours only stay clean if they are bright and their greys are plain. Teals need a little light too.
    val warmth = (1 - abs(hue - 38) / 40).coerceAtLeast(0f)
    val coolness = (1 - abs(hue - 185) / 50).coerceAtLeast(0f)
    val ink = when {
        // Over a photo the clock has to stand clear of any colour behind it.
        photo && dark -> lerp(Color(0xFFF2F2F4), vivid(.86f, hue, .1f), strength)
        photo -> lerp(Color(0xFF151517), vivid(.36f, deep(hue), .19f), strength)
        colourful -> vivid(if (dark) .68f + warmth * .04f else .52f + warmth * .15f + coolness * .08f, hue)
        dark -> Color(0xFFE8E8EA)
        else -> Color(0xFF151517)
    }
    fun grey(lightness: Float, chroma: Float) = oklch(lightness, if (colourful) chroma * (1 - warmth) else 0f, hue)
    return if (dark) Palette(grey(.15f, .014f), ink, grey(.94f, .012f), true, photo)
    else Palette(grey(.968f, .006f), ink, grey(.2f, .04f), false, photo)
}

/** Orange this deep is brown. Crimson is not. */
private fun deep(hue: Float) = if (hue in 15f..95f) 15f else hue

/** Between orange and green every deep colour is some kind of brown, so step round them. */
private fun clean(hue: Float) = when (hue) {
    in 38f..95f -> 38f
    in 95f..145f -> 145f
    else -> hue
}

/** The first of [others] that can still be told from [first] once it is as light or [dark] as the clock, or else the colour opposite it. */
fun second(first: Color, others: List<Color>, vararg dark: Boolean, photo: Boolean = true): Color {
    fun seen(colour: Color) = dark.map { Lab(palette(colour, it, photo).ink.toArgb()) }
    val mine = seen(first)
    return others.find { other -> Lab(other.toArgb()).strength > .5f && seen(other).zip(mine).all { (a, b) -> a.far(b) > .11f } }
        ?: Lab(first.toArgb()).run { oklch(.6f, .15f, if (strength < .5f) 25f else (hue + 180) % 360) }
}

/** The strongest colour of this lightness and hue that a screen can show, up to a limit. */
fun vivid(lightness: Float, hue: Float, most: Float = .24f): Color {
    var chroma = most
    while (chroma > .02f && !shows(lightness, chroma, hue)) chroma -= .005f
    return oklch(lightness, chroma, hue)
}

/** The colour of an app: how strong, and which. Each style wants it lighter or darker. */
class Tone(private val chroma: Float, private val hue: Float) {
    private val strong = if (chroma < .03f) 0f else 1f
    private val warm = strong > 0 && hue in 32f..105f
    private fun tint(lightness: Float, most: Float, towards: Float = .1f) =
        vivid(lightness, if (warm) lerp(30f, hue, towards) else hue, most * strong)

    fun own(dark: Boolean) =
        if (dark) tint(.76f, min(chroma + .02f, .17f), .35f) else tint(if (warm) .65f else .56f, min(chroma + .04f, .21f))
    fun tile(dark: Boolean) = if (!dark) tint(.895f, .065f) else if (warm) tint(.4f, .14f) else tint(.33f, .085f)
    fun onTile(dark: Boolean) = if (dark) tint(.87f, .1f) else if (warm) tint(.55f, .2f) else tint(.43f, .16f)
    val pale get() = tint(.95f, .025f).toArgb()
}

class Lab(argb: Int) {
    private val lab = Color(argb).convert(ColorSpaces.Oklab)
    val a = lab.green
    val b = lab.blue
    val chroma = hypot(a, b)
    val hue get() = hue(a, b)
    /** From grey to a colour worth the name. */
    val strength get() = smooth(.02f, .06f, chroma)
    fun far(other: Lab) = hypot(hypot(a - other.a, b - other.b), lab.red - other.lab.red)
}

fun hue(a: Float, b: Float) = (atan2(b, a) * 180 / PI.toFloat() + 360) % 360

fun oklch(l: Float, c: Float, hue: Float): Color {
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

private val Text = FontFamily(
    Font(R.font.geist, variationSettings = FontVariation.Settings(FontVariation.weight(450))),
    Font(R.font.geist, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
)

// Three sizes of words, and no others.
val Title = TextStyle(fontFamily = Text, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, letterSpacing = (-.025).em)
val Body = TextStyle(fontFamily = Text, fontSize = 18.sp, letterSpacing = (-.01).em)
val Label = TextStyle(fontFamily = Text, fontSize = 15.sp)
/** The number in a bubble on an icon. */
val Number = TextStyle(fontFamily = Text, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)

/** Characters in one style, each measured once. */
class Glyphs(private val measurer: TextMeasurer, private val style: TextStyle) {
    private val known = HashMap<Char, TextLayoutResult>()
    operator fun get(char: Char) = known.getOrPut(char) { measurer.measure(char.toString(), style) }
}

/** Everything on the ground starts this far in. Glass reaches out to [SIDE]. */
const val MARGIN = 24
const val SIDE = 16
/** How far the halo of small words on a photo reaches. */
const val HALO = 5
/** An app, wherever it stands in a list, and the space from there to its name. */
const val ICON = 48
const val GAP = 16
