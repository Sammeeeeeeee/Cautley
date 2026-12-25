package app.cautley

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.core.text.util.LocalePreferences
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/** The weather on the home screen: whether, where, and which. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WeatherRoom(choices: Choices, forecast: Forecast, palette: Palette, back: () -> Unit) {
    var asked by remember { mutableStateOf<Unit?>(null) }
    Box(Modifier.fillMaxSize()) {
        Hall("Weather", palette, back, if (asked == null) Modifier else Modifier.clearAndSetSemantics {}) {
            Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(ending())) {
                Switch("Show the weather", choices.weather, null, palette, Modifier.fillMaxWidth(), DrawScope::sleet) { if (it) asked = Unit else choices.weather = false }
                if (!choices.weather) return@Column
                Where(choices, forecast, palette)
                FlowRow(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp), maxItemsInEachRow = columns()) {
                    for (kind in Element.entries) Switch(kind.says, kind in choices.kinds, null, palette, Modifier.weight(1f), kind.sign) {
                        choices.kinds = if (it) choices.kinds + kind else choices.kinds - kind
                    }
                    if (Element.entries.size % columns() != 0) Box(Modifier.weight(1f))
                }
            }
        }
        Card(asked, { "Let Cautley use the internet?" }, palette, { asked = null }, {
            listOf(Answer("Don’t allow") { asked = null }, Answer("Allow") { asked = null; choices.weather = true })
        }) {
            BasicText(
                "Only for the weather. Open-Meteo gets the town, not where you are, and sees your IP address, as any website does.",
                Modifier.padding(bottom = 22.dp), Label.copy(color = palette.quiet, textAlign = TextAlign.Center),
            )
        }
    }
}

/** The town, which can be typed over, and what the weather there is now. */
@Composable
private fun Where(choices: Choices, forecast: Forecast, palette: Palette) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val place = remember(choices.place) { forecast.place() }
    var typed by remember(place) { mutableStateOf(place?.name.orEmpty()) }
    var found by remember(place) { mutableStateOf<List<Town>?>(emptyList()) }
    var looked by remember(place) { mutableStateOf("") }
    LaunchedEffect(typed) {
        found = emptyList()
        looked = ""
        if (typed == place?.name.orEmpty() || typed.trim().length < 2) return@LaunchedEffect
        // Not at every letter.
        delay(500)
        found = forecast.find(typed)
        looked = typed
    }
    BasicTextField(
        typed, { typed = it },
        Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 52.dp).semantics { contentDescription = "Town" },
        textStyle = Body.copy(color = palette.text, fontWeight = FontWeight.SemiBold), singleLine = true, cursorBrush = SolidColor(palette.ink),
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words),
        decorationBox = { field ->
            Box(Modifier.background(palette.text.copy(alpha = .07f), RoundedCornerShape(26.dp)).padding(horizontal = 18.dp, vertical = 14.dp)) {
                if (typed.isEmpty()) BasicText("Town", style = Body.copy(color = palette.quiet))
                field()
            }
        },
    )
    val all = found
    if (all == null) Quiet("No connection", palette)
    else if (all.isEmpty() && looked.isNotEmpty() && looked == typed) Quiet("No such town", palette)
    else for (town in all) Line(town.name, palette) {
        choices.place = "$town"
        focus.clearFocus()
    }
    if (typed != place?.name.orEmpty()) return
    val now = System.currentTimeMillis()
    val hour = forecast.hours.find { it.at * 1000 >= now }
    if (hour != null) Quiet("${hour.says()}, ${degrees(hour.warm)}", palette)
    BasicText("Weather data by Open-Meteo.com", Modifier.clickable(null, null, role = Role.Button) { context.go(Intent(Intent.ACTION_VIEW, Forecast.SOURCE.toUri())) }.padding(horizontal = 18.dp, vertical = 8.dp), Label.copy(color = palette.ink, fontWeight = FontWeight.SemiBold))
}

@Composable
private fun Quiet(says: String, palette: Palette) = BasicText(says, Modifier.padding(horizontal = 18.dp, vertical = 8.dp), Label.copy(color = palette.quiet), overflow = TextOverflow.Ellipsis, maxLines = 1)

/** What it is that hour, in words. */
private fun Hour.says() = when (code) {
    0 -> "Clear"
    1 -> "Mostly clear"
    2 -> "Partly cloudy"
    3 -> "Overcast"
    45 -> "Fog"
    48 -> "Freezing fog"
    51 -> "Light drizzle"
    53 -> "Drizzle"
    55 -> "Heavy drizzle"
    56 -> "Light freezing drizzle"
    57 -> "Freezing drizzle"
    61 -> "Light rain"
    63 -> "Rain"
    65 -> "Heavy rain"
    66 -> "Light freezing rain"
    67 -> "Freezing rain"
    71 -> "Light snow"
    73 -> "Snow"
    75 -> "Heavy snow"
    77 -> "Snow grains"
    80 -> "Light showers"
    81 -> "Showers"
    82 -> "Violent showers"
    85 -> "Light snow showers"
    86 -> "Heavy snow showers"
    95 -> "Thunderstorm"
    96 -> "Thunderstorm with hail"
    97 -> "Heavy thunderstorm"
    99 -> "Thunderstorm with heavy hail"
    else -> "Weather"
}

/** As warm as this, the way the person counts it. */
private fun degrees(warm: Float) = if (LocalePreferences.getTemperatureUnit() == LocalePreferences.TemperatureUnit.FAHRENHEIT) "${(warm * 1.8f + 32).roundToInt()}°F" else "${warm.roundToInt()}°C"

private val Element.sign: DrawScope.(Color, Float) -> Unit
    get() = when (this) {
        Element.Clouds -> DrawScope::cloud
        Element.Fog -> DrawScope::mist
        Element.Rain -> DrawScope::drops
        Element.Ice -> DrawScope::hanging
        Element.Snow -> DrawScope::flake
        Element.Hail -> DrawScope::stones
        Element.Lightning -> DrawScope::bolt
        Element.Wind -> DrawScope::gust
        Element.Frost -> DrawScope::fern
    }

/** So far from the middle, in parts of what a sign takes up. */
private fun DrawScope.at(x: Float, y: Float) = center + Offset(x, y) * (8 * density)

/** A cloud, which drifts in. */
private fun DrawScope.cloud(colour: Color, t: Float) = translate((t - 1) * 3 * density) {
    val shape = Path().apply {
        at(-.55f, .7f).let { moveTo(it.x, it.y) }
        arcTo(Rect(at(-.55f, .2f), 4 * density), 90f, 170f, false)
        arcTo(Rect(at(0f, -.2f), 5 * density), 190f, 150f, false)
        arcTo(Rect(at(.6f, .25f), 3.6f * density), 280f, 170f, false)
        close()
    }
    drawPath(shape, colour, alpha = t.coerceIn(0f, 1f))
    drawPath(shape, colour, style = Stroke(pen, join = StrokeJoin.Round))
}

/** A cloud with something coming out of it, once it is on. */
fun DrawScope.sleet(colour: Color, t: Float) {
    translate(top = -2.4f * t * density) { scale(lerp(1f, .86f, t)) { cloud(colour, t) } }
    for (i in -1..1) drawLine(colour, at(i * .5f + .08f, .75f), at(i * .5f - .05f, lerp(.75f, 1.15f, t)), pen, StrokeCap.Round, alpha = t.coerceIn(0f, 1f))
}

/** Rows of mist, which slide apart. */
private fun DrawScope.mist(colour: Color, t: Float) {
    for (i in -1..1) {
        val aside = i * .3f * t
        drawLine(colour, at(-.8f + aside, i * .6f), at(.8f + aside, i * .6f), pen, StrokeCap.Round)
    }
}

/** Drops, which fall into place. */
private fun DrawScope.drops(colour: Color, t: Float) {
    for (i in -1..1) {
        val y = if (i == 0) lerp(-.5f, .1f, t) else lerp(.1f, -.3f, t)
        drawLine(colour, at(i * .65f + .12f, y - .45f), at(i * .65f - .12f, y + .45f), pen, StrokeCap.Round)
    }
}

/** Icicles, which grow. */
private fun DrawScope.hanging(colour: Color, t: Float) {
    drawLine(colour, at(-1f, -.8f), at(1f, -.8f), pen, StrokeCap.Round)
    for (i in -1..1) {
        val shape = Path().apply {
            at(i * .62f - .28f, -.7f).let { moveTo(it.x, it.y) }
            at(i * .62f, lerp(-.2f, if (i == 0) 1.05f else .45f, t)).let { lineTo(it.x, it.y) }
            at(i * .62f + .28f, -.7f).let { lineTo(it.x, it.y) }
        }
        drawPath(shape, colour)
    }
}

/** A flake, which turns. */
private fun DrawScope.flake(colour: Color, t: Float) = rotate(60 * t) {
    for (i in 0..5) rotate(60f * i) {
        drawLine(colour, center, at(0f, -1.05f), pen, StrokeCap.Round)
        for (side in listOf(-1, 1)) drawLine(colour, at(0f, -.62f), at(side * .3f, -.92f), pen * .85f, StrokeCap.Round)
    }
}

/** Stones, which bounce. */
private fun DrawScope.stones(colour: Color, t: Float) {
    val up = sin(t * PI.toFloat()) * .5f
    drawCircle(colour, 2.9f * density, at(-.55f, .5f - up))
    drawCircle(colour, 2.3f * density, at(.6f, .62f - up * .6f))
    drawCircle(colour, 2.5f * density, at(.12f, -.6f + up * .4f))
}

/** Lightning, which strikes. */
private fun DrawScope.bolt(colour: Color, t: Float) {
    val shape = Path().apply {
        for ((i, spot) in listOf(at(.3f, -1.1f), at(-.65f, .2f), at(0f, .2f), at(-.25f, 1.1f), at(.7f, -.25f), at(.05f, -.25f)).withIndex()) if (i == 0) moveTo(spot.x, spot.y) else lineTo(spot.x, spot.y)
        close()
    }
    drawPath(shape, colour, alpha = t.coerceIn(0f, 1f))
    drawPath(shape, colour, style = Stroke(pen * .85f, join = StrokeJoin.Round))
}

/** Wind, which blows past. */
private fun DrawScope.gust(colour: Color, t: Float) {
    for (i in 0..1) {
        val y = if (i == 0) -.15f else .4f
        val end = lerp(.1f, if (i == 0) .45f else .3f, t)
        val way = if (i == 0) -1 else 1
        drawLine(colour, at(-1f + i * .3f, y), at(end, y), pen, StrokeCap.Round)
        drawArc(colour, if (way < 0) 90f else -90f, way * 230f, false, at(end, y) - Offset(2.6f * density, if (way < 0) 5.2f * density else 0f), Size(5.2f * density, 5.2f * density), style = Stroke(pen, cap = StrokeCap.Round))
    }
}

/** Frost, which spreads. */
private fun DrawScope.fern(colour: Color, t: Float) {
    drawLine(colour, at(-.85f, .85f), at(.85f, -.85f), pen, StrokeCap.Round)
    for (i in 0..2) {
        val from = -.5f + i * .45f
        val long = lerp(.25f, .7f - i * .16f, t)
        drawLine(colour, at(from, -from), at(from + long, -from), pen, StrokeCap.Round)
        drawLine(colour, at(from, -from), at(from, -from - long), pen, StrokeCap.Round)
    }
}
