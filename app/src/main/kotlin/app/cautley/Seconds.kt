package app.cautley

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import java.nio.ByteBuffer
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** How the clock counts the seconds. The first ones say how many, the last ones only show it. */
enum class Seconds(val says: String) {
    None("No seconds"), Punched("Punched"), Full("In full"), Level("Level"), Woven("Woven"), Tape("Tape"), Travel("Travelling"), Perched("Perched"),
    Rise("Filling up"), Weight("Gaining weight"), Shadow("Shadow");

    /** Whether it can be read, and not only seen. */
    val read get() = this < Rise

    /** Whether something moves on the way from one second to the next. */
    fun glides(face: Face) = this == Level || this == Tape || this == Travel || this == Rise || this == Shadow || this == Full && face == Face.Dial
}

/** Where the date goes. */
enum class Day(val says: String) {
    None("No date"), Line("Date with events"), Between("Date between lines"), Row("Date in the clock"), Week("Week")
}

/** Counts the seconds while somebody can see them. It never goes back to 0, so whatever turns with it keeps turning. */
class Beat {
    private var first = 0L
    private val way = Animatable(0f)
    /** Since the first minute, on the way from one second to the next. */
    val passed get() = way.value
    val now get() = floor(passed + .02f).toInt().mod(60)
    /** How far through the minute. */
    val part get() = passed.mod(60f) / 60

    /** Moves [every] so many seconds. */
    suspend fun count(glides: Boolean, every: Int) {
        first = System.currentTimeMillis() / 60_000 * 60
        way.snapTo((System.currentTimeMillis() / 1000 - first).toFloat())
        while (true) {
            delay(every * 1000 - System.currentTimeMillis() % (every * 1000))
            val to = (System.currentTimeMillis() / 1000 - first).toFloat()
            if (glides) way.animateTo(to, tween(240)) else way.snapTo(to)
        }
    }
}

@Composable
fun beat(on: Boolean, glides: Boolean, every: Int): Beat {
    val beat = remember { Beat() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(on, glides, every) { if (on) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { beat.count(glides, every) } }
    return beat
}

/** Writes [text] with its foot at [at]. [along] is how much of it is to the left of that. */
fun DrawScope.write(cut: Cut, text: String, at: Offset, size: Float, colour: Color, along: Float = 0f, alpha: Float = 1f, halo: Color? = null, stands: ((String, Offset, Float) -> Unit)? = null) {
    val glyph = cut[text]
    stands?.invoke(text, at - Offset(lerp(glyph.left, glyph.right, along) * size, 0f), size)
    withTransform({
        translate(at.x, at.y)
        scale(size, size, Offset.Zero)
        translate(-lerp(glyph.left, glyph.right, along), 0f)
    }) { small(glyph.path, colour, alpha, halo, size) }
}

private val inked = Paint(Paint.ANTI_ALIAS_FLAG)

/** Draws the outline of small letters, with a [halo] if they need one. Everything is drawn [by] times as big. */
fun DrawScope.small(path: Path, colour: Color, alpha: Float, halo: Color?, by: Float = 1f) {
    inked.color = colour.copy(alpha = colour.alpha * alpha).toArgb()
    if (halo == null) inked.clearShadowLayer() else inked.setShadowLayer(HALO * density / by, 0f, 0f, halo.copy(alpha = halo.alpha * alpha).toArgb())
    drawContext.canvas.nativeCanvas.drawPath(path, inked)
}

/** In the digits that the language of the phone writes the time in. */
fun two(second: Int) = "%02d".format(second)

/** Writes a number of two digits, each in a place of its own, so that neither moves when the other changes. */
fun DrawScope.count(cut: Cut, number: Int, at: Offset, size: Float, colour: Color, alpha: Float = 1f, halo: Color? = null, stands: ((String, Offset, Float) -> Unit)? = null) {
    val apart = cut.wide + .05f
    val left = at.x - (cut.wide + apart) / 2 * size
    two(number).forEachIndexed { i, it -> write(cut, it.toString(), Offset(left + (cut.wide / 2 + i * apart) * size, at.y), size, colour, .5f, alpha, halo, stands) }
}

/** Rows of the number, to fill the clock with. */
class Weave {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var made = 0L
    private var shader: BitmapShader? = null

    fun paint(cut: Cut, second: Int, size: Float, ink: Color, alpha: Float): Paint {
        val key = second.toLong() or (ink.toArgb().toLong() shl 8) or (size.toLong() shl 42)
        if (key != made) {
            made = key
            val text = two(second)
            val wide = (cut.wide * 2.32f * size).roundToInt()
            val row = (cut.cap * 1.34f * size).roundToInt()
            // Two rows, the second moved along by half.
            val tile = createBitmap(wide, row * 2)
            val canvas = Canvas(tile)
            val write = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink.toArgb() }
            for ((x, y) in listOf(.5f to 1, 0f to 2, 1f to 2)) {
                val path = Path()
                val glyph = cut[text]
                glyph.path.transform(Matrix().apply {
                    setTranslate(-(glyph.left + glyph.right) / 2, 0f)
                    postScale(size, size)
                    postTranslate(x * wide, y * row - cut.cap * .17f * size)
                }, path)
                canvas.drawPath(path, write)
            }
            shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
        paint.shader = shader
        paint.alpha = (alpha * 255).roundToInt()
        return paint
    }
}

/** A long shadow of [path], turned to where a second hand would point. */
fun shadow(path: Path, turns: Float, far: Float, into: Path): Path {
    val x = sin(turns * 2 * PI.toFloat())
    val y = -cos(turns * 2 * PI.toFloat())
    into.rewind()
    // Close enough together that the steps do not show.
    for (i in 1..STEPS) into.addPath(path, x * far * i / STEPS, y * far * i / STEPS)
    return into
}

private const val STEPS = 18

/** Somewhere in a figure with room for a number: where, for a size of 1 seen from the middle of its foot, and how [high] the number may be. */
class Spot(val at: Offset, val high: Float)

/** How high a number of seconds can be that has to fit into any of the digits, for a size of 1. */
fun Cut.solid(small: Cut) = solid.getOrPut(this) { ('0'..'9').minOf { digit -> roomiest(this[digit.toString()].run { Path(path).apply { offset(-middle, 0f) } }, 0f, small).high } }
private val solid = ConcurrentHashMap<Cut, Float>()

/** Finds the biggest place for a number in [shape], above [low] and clear of what is [hidden], and of the ones as good as each other the one closest to the middle. */
fun roomiest(shape: Path, low: Float, small: Cut, hidden: Bitmap? = null, area: RectF? = null): Spot {
    val wider = (2 * small.wide + .05f) / small.cap
    val scale = 140f
    val wide = 170
    val tall = 170
    val seen = createBitmap(wide, tall, Bitmap.Config.ALPHA_8)
    val path = Path()
    val lay = Matrix().apply { setScale(scale / wider, scale); postTranslate(wide / 2f, tall - 10f) }
    shape.transform(lay, path)
    val canvas = Canvas(seen)
    canvas.drawPath(path, Paint())
    if (hidden != null && area != null) {
        canvas.setMatrix(lay)
        canvas.drawBitmap(hidden, null, area, Paint(Paint.FILTER_BITMAP_FLAG).apply { blendMode = BlendMode.DST_OUT })
    }
    val row = seen.rowBytes
    val ink = ByteBuffer.allocate(row * tall).also(seen::copyPixelsToBuffer).array()
    // Drawn that much narrower, such a box is a square. This is the biggest one that ends at each pixel.
    val square = Array(tall) { IntArray(wide) }
    var best = 0
    var left = wide
    var right = 0
    var top = tall
    val foot = tall - 10 + (low * scale).roundToInt()
    for (y in 1 until tall) for (x in 1 until wide) {
        if (ink[y * row + x] >= 0) continue
        left = min(left, x)
        right = max(right, x)
        top = min(top, y)
        square[y][x] = min(square[y - 1][x], min(square[y][x - 1], square[y - 1][x - 1])) + 1
        if (y <= foot) best = max(best, square[y][x])
    }
    val middle = Offset((left + right) / 2f, (top + min(foot, tall - 10)) / 2f)
    var closest = Float.MAX_VALUE
    var at = middle
    for (y in 1..min(foot, tall - 1)) for (x in 1 until wide) if (square[y][x] >= best * .94f && best > 0) {
        val here = Offset(x - best * .47f, y - best * .47f)
        val far = hypot((here.x - middle.x) * wider, here.y - middle.y)
        if (far < closest) {
            closest = far
            at = here
        }
    }
    return Spot(Offset((at.x - wide / 2f) / scale * wider, (at.y - tall + 10) / scale), best / scale * .72f)
}

/** The numbers sliding past along [line], the one it is now in a disc of its own. */
fun DrawScope.tape(beat: Beat, line: Rect, cut: Cut, palette: Palette, dp: Float, alpha: Float, stands: (String, Offset, Float) -> Unit) {
    val step = 47 * dp
    val half = line.width / 2
    val middle = line.center.x
    val from = beat.passed
    val here = (from + .5f).toInt()
    drawCircle(palette.ink, DISC * dp * alpha, Offset(middle, line.top))
    stands(DISCS, Offset(middle, line.top), DISC * dp)
    for (i in here - 4..here + 4) {
        val off = i - from
        val near = 1 - smooth(.12f, .5f, abs(off))
        count(
            cut, i.mod(60), Offset(middle + off * step, line.top + 5.4f * dp), 15 * dp,
            lerp(palette.text, palette.ground, near), alpha * (1 - smooth(half - 50 * dp, half, abs(off * step))), palette.halo.run { copy(alpha = this.alpha * (1 - near)) },
            // Those on the disc are part of it.
            stands.takeIf { near < .5f && abs(off * step) < half - 25 * dp },
        )
    }
}

/** Stands for the disc that something is on. */
const val DISCS = "disc"

/** This week: the first letter of each day, and for today, which is [at], its number. */
class Week(context: Context, now: Long) {
    private val today = Calendar.getInstance().apply { timeInMillis = now }
    private val locale = context.resources.configuration.locales[0]
    /** Whether it is read from the right. */
    val back = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
    val at = (today.get(Calendar.DAY_OF_WEEK) - today.firstDayOfWeek + 7) % 7
    val days = List(7) {
        if (it == at) "%d".format(today.get(Calendar.DAY_OF_MONTH))
        else DayOfWeek.SUNDAY.plus(today.firstDayOfWeek - 1L + it).getDisplayName(TextStyle.NARROW_STANDALONE, locale)
    }
}

/** The [week] along [line], with today's number in a disc. */
fun DrawScope.week(week: Week, line: Rect, cut: Cut, palette: Palette, dp: Float, alpha: Float, stands: (String, Offset, Float) -> Unit) = week.days.forEachIndexed { i, text ->
    val along = lerp(DISC * dp, line.width - DISC * dp, i / 6f)
    val at = Offset(if (week.back) line.right - along else line.left + along, line.top)
    val today = i == week.at
    if (today) {
        drawCircle(palette.ink, DISC * dp * alpha, at)
        stands(DISCS, at, DISC * dp)
    }
    write(cut, text, at + Offset(0f, 5.4f * dp), 15 * dp, if (today) palette.ground else palette.text, .5f, alpha * if (today || i > week.at) 1f else .7f, palette.halo.takeIf { !today }, stands.takeIf { !today })
}
