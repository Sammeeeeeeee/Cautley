package app.cautley

import android.text.format.DateFormat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import kotlinx.coroutines.delay
import kotlin.math.min

/** Two lines of digits, as wide as the margins let them be. The lower one stands behind the dock so the glass has something to bend. */
val Stage.digits: Float get() = min((size.width - 2 * MARGIN * dp) / 1.016f, (dockY - statusBar - 16 * dp) / 1.473f)
val Stage.clock: Rect
    get() {
        val half = digits * .508f
        val foot = foot
        return Rect(size.width / 2 - half * shrunk, foot - digits * 1.473f * shrunk, size.width / 2 + half * shrunk, foot - 30 * dp)
    }

/** What the clock stands on, and how much smaller it gets when the dock needs the room. */
private val Stage.foot get() = dockY - 8 * dp - rise * (1 - smooth(0f, .4f, motion.open))
private val Stage.shrunk get() = ((foot - statusBar - 46 * dp) / (digits * 1.473f)).coerceIn(.3f, 1f)

/** Anything that stands on the clock goes wherever its top line goes. */
fun Stage.withClock(layer: GraphicsLayerScope) = with(layer) {
    translationX = -motion.lateOut(0f) * motion.side * this@withClock.size.width * 1.15f
    translationY = arriving(0) - motion.clockOpen() * travel * 1.18f
}

/** The digits come up from behind the dock whenever the home screen does, the lower ones first. */
private fun Stage.arriving(lower: Int) = (1 - motion.arrived) * (74 - 40 * lower) * dp

@Composable
fun Clock(now: Long, stage: Stage, palette: Palette) {
    val context = LocalContext.current
    val time = DateFormat.format(if (DateFormat.is24HourFormat(context)) "HHmm" else "hhmm", now).toString()
    val measurer = rememberTextMeasurer(16)
    val figures = remember { List(4) { Figure(time[it]) } }
    val last = remember { longArrayOf(now) }
    LaunchedEffect(now) {
        last[0] = now
    }
    figures.forEachIndexed { i, figure ->
        LaunchedEffect(time[i]) { figure.become(time[i], animate = now - last[0] in 1..61_000, after = (3 - i) * 60L) }
    }
    Canvas(Modifier.fillMaxSize()) {
        if (stage.size.height == 0f) return@Canvas
        val motion = stage.motion
        val up = motion.clockOpen()
        val cell = measurer.digit('0', stage.digits, this).size.width - .052f * stage.digits
        val foot = stage.foot
        val pivot = Offset(size.width / 2, foot)
        figures.forEachIndexed { i, figure ->
            val lower = i / 2
            val text = measurer.digit(figure.shown, stage.digits, this)
            val stand = foot - (1 - lower) * .773f * stage.digits
            val y = stand + figure.sunk * (size.height - stand + stage.digits * .75f) - up * stage.travel * (1.15f + .03f * (1 - lower)) + stage.arriving(lower)
            val aside = motion.lateOut(lower * .04f) * motion.side * size.width * 1.15f
            val x = size.width / 2 + (i % 2 - .5f) * cell - aside
            scale(stage.shrunk, pivot) { drawText(text, palette.ink, Offset(x - text.size.width / 2f, y - text.firstBaseline)) }
        }
    }
}

private fun TextMeasurer.digit(digit: Char, size: Float, density: androidx.compose.ui.unit.Density) = measure(
    digit.toString(),
    TextStyle(fontFamily = Digits, fontWeight = FontWeight.Medium, fontSize = with(density) { size.toSp() }),
)

/** A digit that sinks behind the dock and comes back up as the next one. */
private class Figure(first: Char) {
    var shown by mutableStateOf(first)
        private set
    private val depth = Animatable(0f)
    val sunk get() = depth.value

    suspend fun become(digit: Char, animate: Boolean, after: Long) {
        if (digit != shown && animate) {
            delay(after)
            depth.animateTo(1f, tween(420, easing = FastOutLinearInEasing))
            shown = digit
            depth.animateTo(0f, spring(.7f, 90f, .0005f))
        } else {
            shown = digit
            depth.snapTo(0f)
        }
    }
}
