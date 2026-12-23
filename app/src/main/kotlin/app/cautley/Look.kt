package app.cautley

import android.content.Context
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.annotation.FontRes
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asComposePath
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** How the clock is laid out. */
enum class Face(val says: String) {
    Stacked("Two lines"), Line("One line"), Hour("Big hour"), Dial("Dial"),
    Words("Words"), Loose("Loose"), Sun("Sun"), Corner("Corner");

    /** Whether it is made of letters or digits, so that the type matters. */
    val written get() = this != Dial && this != Sun

    /** Tall enough for the next event to stand on. Above the others it would be lost in the photo. */
    val tall get() = this == Stacked || this == Loose
}

/** What the clock is set in, and how much room its digits want [beside] and [below] each other, for a size of 1. */
enum class Type(val says: String, @FontRes val font: Int, val weight: Int?, val beside: Float, val below: Float) {
    Familjen("Familjen", R.font.familjen, 500, .014f, .111f),
    Hairline("Hairline", R.font.geist, 250, .09f, .085f),
    Condensed("Condensed", R.font.bricolage, null, .05f, .085f),
    Serif("Soft serif", R.font.fraunces, null, .05f, .085f),
    Wide("Wide", R.font.unbounded, null, .05f, .085f),
    Tall("Tall", R.font.shoulders, null, .03f, .05f),
    Dots("Dots", R.font.doto, null, .05f, .085f),
    Bubble("Bubble", R.font.bagel, null, 0f, .05f),
}

enum class Fill(val says: String) { Solid("Solid"), Outline("Outline"), Glass("Glass"), Window("Window") }

enum class Tint(val says: String) {
    First("Wallpaper's colour"), Second("Its second colour"), Two("Two colours"), Four("Four colours"),
    Plain("No colour"), Block("Coloured ground"), Hue("Any colour"),
}

/** The outlines of a typeface, for a size of 1. */
class Cut private constructor(context: Context, val type: Type, weight: Int?, private val spacing: Float) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = context.resources.getFont(type.font)
        weight?.let { fontVariationSettings = "'wght' $it" }
        textSize = EM
    }
    private val cut = HashMap<String, Glyph>()

    /** How wide the widest digit is, and how high the highest. */
    val wide: Float
    val cap: Float

    init {
        val digits = ('0'..'9').map { this[it.toString()] }
        // Familjen's digits are all as wide as each other, and stand as they always have.
        wide = if (type == Type.Familjen) .501f else digits.maxOf { it.right - it.left }
        cap = if (type == Type.Familjen) .662f else digits.maxOf { it.high }
    }

    @Synchronized
    operator fun get(text: String) = cut.getOrPut(text) { cut(text, if (text.length > 1) spacing else 0f) }

    /** [text] with its letters so far apart that it is [wide] wide, or on its own if it is wider than that. */
    @Synchronized
    fun spread(text: String, wide: Float): Glyph {
        val own = cut(text, 0f)
        return cut(text, ((wide - (own.right - own.left)) / (text.length - 1).coerceAtLeast(1)).coerceAtLeast(0f))
    }

    private fun cut(text: String, spacing: Float): Glyph {
        paint.letterSpacing = spacing
        val path = Path()
        paint.getTextPath(text, 0, text.length, 0f, 0f, path)
        path.transform(Matrix().apply { setScale(1 / EM, 1 / EM) })
        val ink = RectF().also { path.computeBounds(it, true) }
        val advance = paint.measureText(text) / EM
        return if (type == Type.Familjen && text.length == 1) Glyph(path, 0f, advance, -ink.top) else Glyph(path, ink.left, ink.right, -ink.top)
    }

    /** Puts [says], or [shape] in place of it, where [mark] is, with the middle of its foot at [foot]. */
    fun lay(mark: Mark, says: String, shape: Path?, foot: Offset, by: Float, matrix: Matrix, into: Path) {
        val glyph = if (shape == null) this[says] else null
        matrix.setTranslate(if (glyph == null) 0f else -(glyph.left + glyph.right) / 2, 0f)
        if (mark.turn != 0f) matrix.postRotate(mark.turn, 0f, -cap * .53f)
        matrix.postScale(mark.size * by, mark.size * by)
        matrix.postTranslate(foot.x, foot.y)
        (shape ?: glyph!!.path).transform(matrix, into)
    }

    companion object {
        private const val EM = 1000f
        private val all = ConcurrentHashMap<Pair<Type, Int?>, Cut>()
        fun of(context: Context, type: Type, weight: Int? = type.weight) =
            all.getOrPut(type to weight) { Cut(context.applicationContext, type, weight, if (type == Type.Hairline) 0f else -.032f) }

        /** What the small numbers and the date are written in. */
        fun small(context: Context) = of(context, Type.Hairline, 600)
    }
}

class Glyph(val path: Path, val left: Float, val right: Float, val high: Float) {
    val shape = path.asComposePath()
}

/**
 * One thing the clock says. [at] is the middle of its foot, seen from the middle of the clock's foot.
 * What is on one [line] goes behind something together, and what has the same [slot] turns from one into the other.
 */
class Mark(
    val says: String, val at: Offset, val size: Float, val lower: Boolean, val slot: Int, val line: Int,
    val hue: Int = min(slot, 3), val turn: Float = 0f, val shape: Path? = null,
)

/** A clock at rest: what it says and where, and the room that takes, seen from the middle of its foot. */
class Form(val places: List<Mark>, val box: Rect) {
    constructor(places: List<Mark>, wide: Float, tall: Float) : this(places, Rect(-wide / 2, -tall, wide / 2, 0f))
}

/** What stands in for the seconds until they are drawn. */
const val TENS = "tens"
const val ONES = "ones"
const val SPELT = "spelt"

/** What else is part of the clock. */
class Extra(val full: Boolean = false, val gap: Float = 0f, val row: String? = null, val between: Pair<String, Cut>? = null, val spelt: List<String> = emptyList())

/** Sets [said] in [face], no wider than [room] and no taller than [high]. The sun is [through] with this much of its way. */
fun form(face: Face, cut: Cut, said: List<String>, room: Float, high: Float, dp: Float, through: Float = .5f, extra: Extra = Extra()): Form {
    val wide = cut.wide
    val cap = cut.cap
    val beside = cut.type.beside
    // The date on a line of its own takes its room first.
    val date = extra.row?.let(cut::get)
    val dated = if (date == null) 0f else min(room / (date.right - date.left), 150 * dp)
    val above = if (date == null) 0f else 16 * dp + dated * max(date.high, cap)
    // With seconds in full the clock would reach the top. Something has to stay for the line above it.
    val high = high - above - if (extra.full && face.tall) 40 * dp else 0f
    val digits = if (extra.full && face != Face.Words && face != Face.Dial) said + TENS + ONES else said
    val lines = (digits.size + 1) / 2
    val clear = (if (!extra.full) CLEAR else if (face == Face.Words) 2.3f * CLEAR else 1.5f * CLEAR) * dp
    val form = when (face) {
        Face.Line -> {
            val pairs = digits.size / 2
            val size = room / (digits.size * wide + pairs * CLOSE + (pairs - 1) * APART)
            val from = -room / 2 + wide / 2 * size
            Form(digits.mapIndexed { i, it ->
                Mark(it, Offset(from + (i * (wide + CLOSE) + i / 2 * (APART - CLOSE)) * size, -clear), size, true, i, 0)
            }, room, cap * size + clear)
        }
        Face.Hour -> {
            val size = min(room / (2 * wide + beside), (high - 16 * dp) / (cap * 1.4f))
            val step = (wide + beside) * size
            val small = size * .36f
            val up = cap * size * 1.02f + 16 * dp
            val right = step / 2 + wide / 2 * size
            val last = digits.lastIndex
            Form(digits.mapIndexed { i, it ->
                if (i < 2) Mark(it, Offset((i - .5f) * step, 0f), size, true, i, 0)
                else Mark(it, Offset(right - (wide / 2 + (last - i) * (wide + beside) + (last / 2 - i / 2) * APART) * small, -up), small, false, i, 1)
            }, (2 * wide + beside) * size, up + cap * small)
        }
        Face.Words -> {
            val rows = said.size + if (extra.full) 1 else 0
            val size = min(min(room / said.maxOf { cut[it].right - cut[it].left }, 170 * dp), high / (rows * LEADING))
            // The seconds are as big as the longest of them allows, so that they do not jump about.
            val last = if (extra.full) min(size, room / extra.spelt.maxOf { cut[it].right - cut[it].left }) else 0f
            val under = last * LEADING
            val marks = said.mapIndexed { i, it ->
                val half = (cut[it].right - cut[it].left) / 2 * size
                Mark(it, Offset(half - room / 2, -clear - under - (said.lastIndex - i) * LEADING * size), size, i > 0, i, i, min(i * 2, 3))
            }
            Form(
                if (extra.full) marks + Mark(SPELT, Offset(-room / 2, -clear), last, true, 4, said.size) else marks,
                room, clear + under + (said.lastIndex * LEADING + .74f) * size,
            )
        }
        Face.Loose -> {
            val tall = 1.42f + (lines - 2) * .7f
            val size = min(room / 1.05f * .501f / wide, high / (tall * cap / .662f))
            Form(digits.mapIndexed { i, it ->
                val (x, y, turn) = THROWN[i]
                Mark(it, Offset(x * size * wide / .501f, (y - (lines - 2) * .68f) * size * cap / .662f), size, i > 1, i, i / 2, turn = turn)
            }, room, tall * size * cap / .662f)
        }
        Face.Corner -> {
            val size = 92 * dp * .662f / cap
            val step = (wide + beside) * size
            val from = (wide * size - room) / 2
            val low = high - 26 * dp - cap * size
            Form(
                digits.mapIndexed { i, it -> Mark(it, Offset(from + i * step + i / 2 * CLOSE * size, -low), size, false, i, 0) },
                Rect(-room / 2, -low - cap * size, -room / 2 + wide * size + (digits.size - 1) * step + (lines - 1) * CLOSE * size, -low),
            )
        }
        Face.Dial -> min(room, high).let { Form(listOf(Mark(said[0], Offset.Zero, it, true, 0, 0)), it, it) }
        Face.Sun -> {
            val whole = min(256 * dp, high)
            val size = if (said[0] == MOON) whole * .62f else whole
            // At the ends of its way it is half behind the dock.
            val low = (.725f - .55f * sin(PI.toFloat() * through)) * whole - (whole - size) / 2
            Form(listOf(Mark(said[0], Offset((through - .5f) * room * .34f, low), size, true, 0, 0)), whole, whole * .83f)
        }
        Face.Stacked -> {
            val below = cut.type.below
            val size = min(room / (2 * wide + beside), (high - extra.gap) / (lines * cap + (lines - 1) * below + AIR))
            val step = (cap + below) * size
            val marks = digits.mapIndexed { i, it ->
                Mark(it, Offset((i % 2 - .5f) * (wide + beside) * size, (i / 2 - lines + 1) * step - if (i < 2) extra.gap else 0f), size, i > 1, i, i / 2)
            }
            // The date fills the gap between the first two lines from side to side.
            val between = extra.between?.let { (text, small) ->
                val across = (2 * wide + beside) * size - 8 * dp
                val letters = min(16.5f * dp, across / (small[text].right - small[text].left))
                val glyph = small.spread(text, across / letters)
                val path = Path(glyph.path).apply { offset(-(glyph.left + glyph.right) / 2, 0f) }
                Mark(text, Offset(0f, -(lines - 2) * step - (cap + below * .56f) * size - extra.gap / 2 + glyph.high / 2 * letters), letters, false, 7, 8, 0, shape = path)
            }
            Form(marks + listOfNotNull(between), (2 * wide + beside) * size, (lines * cap + (lines - 1) * below + AIR) * size + extra.gap)
        }
    }
    if (date == null) return form
    val top = form.box.top - 16 * dp
    return Form(
        form.places + Mark(extra.row, Offset(0f, top), dated, false, 6, 9, 0),
        form.box.copy(left = min(form.box.left, -room / 2), top = top - dated * max(date.high, cap), right = max(form.box.right, room / 2)),
    )
}

/** How far the lower clocks stand off the dock, to leave most of each figure in sight. */
private const val CLEAR = 20f
private const val CLOSE = .035f
private const val APART = .1f
private const val AIR = .038f
private const val LEADING = .86f
private val THROWN = listOf(
    Triple(-.235f, -.64f, -9f), Triple(.225f, -.7f, 7f), Triple(-.215f, .012f, 6f), Triple(.235f, -.01f, -12f),
    Triple(-.225f, .68f, -8f), Triple(.22f, .67f, 9f),
)

/** What a clock set in words says. In English, the way people say it: "ten oh five", "nine o’clock". */
fun words(hour: Int, minute: Int, english: Boolean, spell: (Int) -> String): List<String> {
    val said = listOf(spell((hour + 11) % 12 + 1))
    val rest = when {
        minute == 0 -> if (english) listOf("o’clock") else emptyList()
        minute < 10 && english -> listOf("oh", spell(minute))
        else -> spell(minute).split('-', ' ', '\u00AD').filter(String::isNotEmpty)
    }
    return (said + rest).let { if (it.size > 3) it.take(2) + it.drop(2).joinToString(" ") else it }
}

/** Where a figure sinks to when it changes: behind the dock, or for one near the top, off the top. */
fun depth(stand: Float, size: Float, whole: Float) = if (stand < whole * .4f) -(stand + size * .1f) else max(0f, whole - stand) + size * .75f
