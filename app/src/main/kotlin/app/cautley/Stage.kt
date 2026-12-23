package app.cautley

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Where everything is, in pixels, for the current state of [motion]. */
class Stage(val motion: Motion, density: Density, private val keyboard: () -> Int) {
    var size by mutableStateOf(Size.Zero)
    var statusBar by mutableFloatStateOf(0f)
    var navigationBar by mutableFloatStateOf(0f)
    /** The keyboard's height last time, so the bar can be there before it. */
    var usualKeyboard by mutableFloatStateOf(0f)

    var letters by mutableStateOf(emptyList<Char>())

    val dp = with(density) { 1.dp.toPx() }
    val row = max(54 * dp, with(density) { 25.sp.toPx() } * 1.7f)
    val column = 48 * dp

    val first get() = statusBar + 56 * dp
    val dockY get() = size.height - max(navigationBar + 8 * dp, 26 * dp) - 38 * dp
    val travel get() = dockY - first
    private val dockHalf get() = min(size.width / 2 - 18 * dp, 220 * dp)

    val keyboardTop: Float
        get() {
            val now = keyboard().toFloat()
            return size.height - lerp(now, max(now, usualKeyboard), motion.hold)
        }

    /** 1 when search waits in its bubble. Pulling the sheet down turns the bubble back into the dock. */
    val gathered get() = motion.gathered * smooth(.4f, 1f, motion.open)

    /** The glass: a dock at 0, a search bar at 1, one shape all the way between. */
    val glass: Rect
        get() {
            val open = motion.open
            val seat = min(keyboardTop - 14 * dp, size.height - max(navigationBar + 8 * dp, 26 * dp)) - 27 * dp
            val y = lerp(dockY, seat, open)
            val turned = smooth(.08f, .9f, open)
            val pull = min(abs(motion.speed) * 2.2f, 9f) * dp
            val half = dockHalf - 4 * dp * turned - pull * 1.6f
            val tall = lerp(38f, 27f, turned) * dp + pull * .9f
            val low = motion.sunk * smooth(.4f, 1f, open) * 130 * dp
            return Rect(
                lerp(size.width / 2 - half, size.width - 80 * dp, gathered),
                y - tall - gathered * dp + low,
                lerp(size.width / 2 + half, size.width - 24 * dp, gathered),
                y + tall + gathered * dp + low,
            )
        }

    fun slot(i: Int, count: Int) = size.width / 2 + (i - (count - 1) / 2f) * (dockHalf - 44 * dp) * 2 / 3

    /** The letters stay put when the rail slips away from under them. */
    val lettersX get() = side(lerp(28f, 20f, motion.free) * dp - (1 - motion.out) * 70 * dp)

    /** The alphabet is the dock turned on its side. */
    val rail: Rect
        get() {
            val x = side(28 * dp - (1 - motion.out) * 70 * dp - motion.free * 110 * dp)
            val tall = (letters.size - 1) * gap / 2 + 22 * dp
            val wide = 17 * dp * (1 + motion.pulse * .06f)
            return Rect(x - wide, railY - tall, x + wide, railY + tall)
        }

    val drop: Rect
        get() {
            val grown = motion.lateOut(.05f).coerceAtLeast(0f)
            val away = 28 * dp + (grown - 1) * 70 * dp + (64 + 10 * motion.free) * dp * grown
            val size = 38 * dp * grown * (1 + motion.pulse * .13f + motion.free * .06f)
            val rush = (abs(motion.dropSpeed) / (2600 * dp)).coerceAtMost(.2f)
            val half = Size(size * (1 - rush * .7f), size * (1 + rush))
            return Rect(Offset(side(away) - half.width, motion.drop - half.height), Size(half.width * 2, half.height * 2))
        }

    private val railY get() = (statusBar + dockY - 38 * dp) / 2
    val gap get() = min(30 * dp, (dockY - 38 * dp - statusBar - 84 * dp) / max(letters.size - 1, 1))

    fun letterY(i: Int) = railY + (i - (letters.size - 1) / 2f) * gap
    fun letterAt(y: Float) = ((y - letterY(0)) / gap).roundToInt().coerceIn(letters.indices)

    /** Rows of one letter gather round it, as far as the screen allows. */
    fun gather(count: Int, i: Int): Float {
        val gap = min(row * 1.06f, (dockY - 60 * dp - first) / count)
        val reach = (count - 1) / 2f * gap
        val middle = letterY(letters.indexOf(motion.letter).coerceAtLeast(0))
        return middle.coerceIn(first + reach, max(first + reach, dockY - 70 * dp - reach)) + (i - (count - 1) / 2f) * gap
    }

    private fun side(inset: Float) = if (motion.side > 0) size.width - inset else inset
}
