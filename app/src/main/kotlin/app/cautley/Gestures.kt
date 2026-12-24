package app.cautley

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** What a finger can do on the home screen. Each is played once, one after another, and again when it is tapped. */
@Composable
fun GestureRoom(palette: Palette, back: () -> Unit, guide: () -> Unit) = Hall("Gestures", palette, back) {
    val feel = LocalFeel.current
    var playing by remember { mutableIntStateOf(0) }
    var times by remember { mutableIntStateOf(0) }
    var all by remember { mutableStateOf(true) }
    val at = remember { Animatable(REST) }
    LaunchedEffect(playing, times) {
        if (playing >= SHOWS.size) return@LaunchedEffect
        if (playing == 0 && all) delay(500)
        at.snapTo(REST)
        at.animateTo(1f, tween(260, easing = LinearEasing))
        at.snapTo(0f)
        at.animateTo(REST, tween(1500, easing = LinearEasing))
        delay(500)
        if (all) playing++
    }
    LazyVerticalGrid(
        GridCells.Fixed(if (LocalDensity.current.fontScale < 1.2f) 3 else 2), Modifier.fillMaxSize(), contentPadding = ending(),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        itemsIndexed(SHOWS) { i, show ->
            Column(
                Modifier.clickable(null, null) {
                    feel.press()
                    all = false
                    playing = i
                    times++
                },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Canvas(Modifier.fillMaxWidth().aspectRatio(.72f)) { Hand(this, palette, if (playing == i) at.value else REST).phone(show.play) }
                BasicText(show.says, Modifier.padding(top = 10.dp), Label.copy(color = palette.text, textAlign = TextAlign.Center))
            }
        }
        item {
            Column(Modifier.clickable(null, null, role = Role.Button, onClick = guide), horizontalAlignment = Alignment.CenterHorizontally) {
                Canvas(Modifier.fillMaxWidth().aspectRatio(.72f)) { Hand(this, palette, REST).phone { start() } }
                BasicText("Start guide", Modifier.padding(top = 10.dp), Label.copy(color = palette.ink, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center))
            }
        }
    }
}

/** Standing still, each one shows how it ends, with the finger still there. */
const val REST = .66f

private class Show(val says: String, val play: Hand.() -> Unit)

private val SHOWS = listOf(
    Show("Swipe up to search") {
        clock(1 - done)
        dock(alpha = 1 - done)
        rows(done, 3)
        for (y in 0..2) for (x in 0..5) bar(.06f + x * .15f, lerp(1f, .7f, done) + y * .095f, .12f, .075f, soft, done)
        bar(.06f, lerp(.86f, .56f, done), .88f, .1f, ink, .85f * done)
        finger(.5f to .84f, .5f to .4f)
    },
    Show("Swipe down the edge for A to Z") {
        clock(1 - done)
        dock(alpha = 1 - done)
        for (i in 0..8) dot(.93f, .2f + i * .062f, .013f, soft, done)
        val y = lerp(.26f, .56f, go)
        dot(.7f, y, .11f, ink, done)
        rows(done, 2, y - .045f)
        finger(.93f to .26f, .93f to .56f)
    },
    Show("Swipe down for notifications") {
        clock()
        dock()
        for (i in 0..1) bar(.07f, lerp(-.2f, .05f + i * .13f, done), .86f, .11f, ink, .85f - i * .35f)
        finger(.5f to .34f, .5f to .66f)
    },
    Show("Swipe the dock for widgets") {
        clock(1f, .16f * done)
        dock(.2f * done)
        bar(.14f, .725f + .14f * (1 - done), .34f, .11f, ink, .85f * done)
        bar(.54f, .725f + .14f * (1 - done), .32f, .11f, soft, done)
        finger(.78f to .905f, .26f to .905f)
    },
    Show("Hold an app for options") {
        clock()
        dock(lifted = done)
        bar(.1f, .8f - .27f * done, .62f, .25f * done, ink, .85f * done)
        finger(.2f to .905f)
    },
    Show("Hold the clock to edit") {
        clock(1 - done)
        for (i in 0..1) bar(.12f + i * .4f, lerp(.4f, .32f, done), .34f, lerp(.4f, .48f, done), ink, .85f * done, .12f)
        dock()
        finger(.5f to .58f)
    },
    Show("Hold a widget to edit") {
        val tall = lerp(.18f, .34f, done)
        clock(1f, tall)
        dock(tall)
        bar(.14f, .885f - tall, .72f, tall - .06f, ink, .85f)
        finger(.5f to .79f, .5f to .62f)
    },
    Show("Double tap to lock") {
        clock()
        dock()
        bar(0f, 0f, 1f, 1f, if (dark) Color.Black else Color(0xFF17171B), smooth(.5f, .6f, t) * back)
        for (from in listOf(.16f, .32f)) dot(.5f, .3f, lerp(.05f, .2f, smooth(from, from + .16f, t)), ink, (1 - smooth(from + .04f, from + .2f, t)) * smooth(from - .02f, from, t))
        dot(.5f, .3f, .075f, ink, smooth(.5f, .6f, t) * back)
    },
)

/** Plays one gesture at [t] on a phone drawn as wide as there is room for. Everything is measured in parts of its screen. */
private class Hand(scope: DrawScope, private val palette: Palette, val t: Float) : DrawScope by scope {
    val dark get() = palette.dark
    val ink = palette.ink
    val soft = palette.text.copy(alpha = .34f)
    val go = smooth(.16f, .56f, t)
    val back = 1 - smooth(REST + .02f, 1f, t)
    val done = go * back
    private val wide = size.height * .5f
    private val screen = Rect(Offset(center.x - wide / 2, 0f), Size(wide, size.height)).deflate(1.5f * density)

    private fun x(part: Float) = screen.left + part * screen.width
    private fun y(part: Float) = screen.top + part * screen.height

    fun phone(play: Hand.() -> Unit) {
        val round = CornerRadius(screen.width * .19f)
        val shape = Path().apply { addRoundRect(RoundRect(screen, round)) }
        drawPath(shape, palette.text.copy(alpha = .05f))
        clipPath(shape) { this@Hand.play() }
        drawPath(shape, palette.text.copy(alpha = .5f), style = Stroke(1.6f * density))
    }

    fun bar(left: Float, top: Float, width: Float, height: Float, colour: Color, alpha: Float = 1f, round: Float = .09f) {
        if (alpha <= 0 || height <= 0) return
        val area = Size(width * screen.width, height * screen.height)
        drawRoundRect(colour, Offset(x(left), y(top)), area, CornerRadius(minOf(round * screen.width, area.minDimension / 2)), alpha = colour.alpha * alpha.coerceIn(0f, 1f))
    }

    fun dot(at: Float, down: Float, r: Float, colour: Color, alpha: Float = 1f) {
        if (alpha > 0) drawCircle(colour, r * screen.width, Offset(x(at), y(down)), alpha = colour.alpha * alpha.coerceIn(0f, 1f))
    }

    /** Four figures over the dock, which grows [up]. */
    fun clock(alpha: Float = 1f, up: Float = 0f) {
        val tall = .19f * (1 - up)
        for (row in 0..1) for (i in 0..1) bar(.18f + i * .34f, .8f - up - (2 - row) * (tall + .02f), .3f, tall, soft, alpha, .1f)
    }

    fun dock(floor: Float = 0f, alpha: Float = 1f, lifted: Float = 0f) {
        bar(.06f, .85f - floor, .88f, .11f + floor, soft, alpha * .7f, .16f)
        for (i in 0..3) dot(.2f + i * .2f, .905f - if (i == 0) .02f * lifted else 0f, .052f * (1 + if (i == 0) lifted * .6f else 0f), if (i == 0 && lifted > 0) ink else soft, alpha)
    }

    fun start() {
        val r = .15f * screen.width
        val mark = Path().apply {
            moveTo(center.x - r * .8f, center.y - r)
            lineTo(center.x + r, center.y)
            lineTo(center.x - r * .8f, center.y + r)
            close()
        }
        drawPath(mark, ink)
        drawPath(mark, ink, style = Stroke(r * .5f, join = StrokeJoin.Round))
    }

    fun rows(shown: Float, count: Int = 6, from: Float = .12f) {
        for (i in 0 until count) {
            val top = from + i * .13f + (1 - shown) * (.3f + i * .06f)
            dot(.17f, top + .045f, .075f, soft, shown)
            bar(.32f, top + .02f, if (i % 2 == 0) .36f else .26f, .05f, soft, shown)
        }
    }

    /** Goes [to] there from where it comes down. With nowhere to go it stays, and presses. */
    fun finger(from: Pair<Float, Float>, to: Pair<Float, Float>? = null) =
        finger(t, Offset(x(from.first), y(from.second)), to?.let { Offset(x(it.first), y(it.second)) }, screen.width * .085f, palette.text, palette.ground)
}

/** A finger comes down at [start] and goes to [end], or stays there and presses. It is all over when [t] is 1. */
fun DrawScope.finger(t: Float, start: Offset, end: Offset?, r: Float, colour: Color, edge: Color, trail: Float = .16f, seen: Float = 1f) {
    val back = 1 - smooth(REST + .02f, 1f, t)
    val go = smooth(.16f, .56f, t)
    val here = smooth(.02f, .12f, t) * back * seen
    if (here <= 0) return
    val at = start + ((end ?: start) - start) * go
    if (end != null) drawLine(colour, start, at, r * 1.5f, StrokeCap.Round, alpha = trail * here)
    else drawCircle(colour, r * (1 + 1.1f * smooth(.1f, .5f, t)), at, alpha = .5f * here * (1 - smooth(.3f, 1f, go * back) * .55f), style = Stroke(1.6f * density))
    drawCircle(edge, r + .8f * density, at, alpha = here, style = Stroke(1.6f * density))
    drawCircle(colour, r * (1.25f - .25f * here), at, alpha = here)
}
