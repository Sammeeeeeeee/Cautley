package app.cautley

import android.content.Context
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.annotation.FontRes
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asComposePath
import java.util.concurrent.ConcurrentHashMap

/** How the clock is laid out. */
enum class Face(val says: String) {
    Stacked("Two lines"), Line("One line"), Hour("Big hour"), Dial("Dial"),
    Words("Words"), Loose("Loose"), Sun("Sun"), Corner("Corner");

    /** Whether it is a disc, not made of letters or digits. */
    val round get() = this == Dial || this == Sun
}

/** What the clock is set in: how heavy, out of what there is, and how much room its digits want [beside] and [below] each other, for a size of 1. */
enum class Type(val says: String, @FontRes val font: Int, val weight: Int, val lightest: Int, val heaviest: Int, val beside: Float, val below: Float) {
    Familjen("Familjen", R.font.familjen, 500, 400, 700, .014f, .111f),
    Hairline("Hairline", R.font.geist, 250, 100, 900, .09f, .085f),
    Condensed("Condensed", R.font.bricolage, 700, 200, 800, .05f, .085f),
    Serif("Soft serif", R.font.fraunces, 600, 100, 900, .05f, .085f),
    Wide("Wide", R.font.unbounded, 600, 200, 900, .05f, .085f),
    Tall("Tall", R.font.shoulders, 800, 100, 900, .03f, .05f),
    Dots("Dots", R.font.doto, 900, 100, 900, .05f, .085f),
    Bubble("Bubble", R.font.bagel, 900, 900, 900, .02f, .05f),
}

enum class Fill(val says: String) { Solid("Solid"), Outline("Outline"), Glass("Glass"), Window("Window") }

enum class Tint(val says: String) {
    First("Wallpaper colour"), Second("Second wallpaper colour"), Two("Two colours"), Four("Four colours"),
    Plain("No colour"), Block("Coloured background"), Hue("Custom colour"),
}

/** The outlines of a typeface, for a size of 1. */
class Cut private constructor(context: Context, val type: Type, weight: Int, private val spacing: Float) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = context.resources.getFont(type.font)
        fontVariationSettings = "'wght' ${weight.coerceIn(type.lightest, type.heaviest)}"
        textSize = EM
    }
    /** Lighter than the typeface comes, it is shaved. */
    private val shaved = (type.lightest - weight).coerceAtLeast(0) * EM * SHAVE
    private val cut = HashMap<String, Glyph>()
    private val steps = HashMap<Pair<String, String>, Float>()

    /** How wide the widest digit is, and how high the highest. */
    val wide: Float
    val cap: Float

    init {
        val digits = ('0'..'9').map { this[it.toString()] }
        wide = digits.maxOf { it.wide }
        cap = digits.maxOf { it.high }
    }

    @Synchronized
    operator fun get(text: String) = cut.getOrPut(text) { cut(text, if (text.length > 1) spacing else 0f) }

    /** [text] with its letters so far apart that it is [wide] wide, or on its own if it is wider than that. */
    @Synchronized
    fun spread(text: String, wide: Float): Glyph {
        val own = this[text]
        return cut(text, ((wide - own.wide) / (text.length - 1).coerceAtLeast(1)).coerceAtLeast(0f))
    }

    /** From the foot of one line of words to the foot of the next: close, unless their letters would meet. */
    @Synchronized
    fun step(from: String, to: String) = steps.getOrPut(from to to) {
        val over = this[from]
        val under = this[to]
        val met = Path(under.path).apply { offset(over.left - under.left, LEADING - AIR); op(over.path, Path.Op.INTERSECT) }
        if (met.isEmpty) LEADING else over.low + under.high + AIR
    }

    private fun cut(text: String, spacing: Float): Glyph {
        paint.letterSpacing = spacing
        val path = Path()
        paint.getTextPath(text, 0, text.length, 0f, 0f, path)
        // Many letters are made of pieces that lie over each other, and an outline would show them.
        path.op(Path(), Path.Op.UNION)
        if (shaved > 0) path.op(Path().also { Paint().apply { style = Paint.Style.STROKE; strokeWidth = shaved * 2 }.getFillPath(path, it) }, Path.Op.DIFFERENCE)
        path.transform(Matrix().apply { setScale(1 / EM, 1 / EM) })
        val ink = RectF().also { path.computeBounds(it, true) }
        return Glyph(path, ink.left, ink.right, -ink.top, ink.bottom)
    }

    /** Puts [says], or [shape] in place of it, where [mark] is, with the middle of its foot at [foot]. */
    fun lay(mark: Mark, says: String, shape: Path?, foot: Offset, by: Float, matrix: Matrix, into: Path) {
        val glyph = if (shape == null) this[says] else null
        matrix.setTranslate(if (glyph == null) 0f else -glyph.middle, 0f)
        if (mark.turn != 0f) matrix.postRotate(mark.turn, 0f, -cap * .53f)
        matrix.postScale(mark.size * by, mark.size * by)
        matrix.postTranslate(foot.x, foot.y)
        (shape ?: glyph!!.path).transform(matrix, into)
    }

    companion object {
        private const val EM = 1000f
        /** How much every step of weight that is missing takes off. */
        private const val SHAVE = .00009f
        private const val LEADING = .86f
        private const val AIR = .04f
        private val all = ConcurrentHashMap<Pair<Type, Int>, Cut>()
        fun of(context: Context, type: Type, weight: Int = type.weight) =
            all.getOrPut(type to weight) { Cut(context.applicationContext, type, weight, if (type == Type.Hairline) 0f else -.032f) }

        /** What the small numbers and the date are written in. */
        fun small(context: Context) = of(context, Type.Hairline, 600)
    }
}

/** [low] is how far it hangs under its foot. */
class Glyph(val path: Path, val left: Float, val right: Float, val high: Float, val low: Float) {
    val shape = path.asComposePath()
    val wide get() = right - left
    val middle get() = (left + right) / 2
}
