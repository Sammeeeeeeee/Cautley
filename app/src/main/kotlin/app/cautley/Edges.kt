package app.cautley

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import android.graphics.Canvas as Sheet
import android.graphics.Path as Shape

/** A place something can lie on or hang from: how far down it is at every [step] from [left]. In dp, like all of this. */
class Ledge(val left: Float, val step: Float, val tops: FloatArray, val seed: Int) {
    val long get() = (tops.size - 1) * step
    fun at(along: Float): Float {
        val i = (along / step).coerceIn(0f, tops.size - 1f)
        val low = i.toInt()
        return lerp(tops[low], tops[min(low + 1, tops.size - 1)], i - low)
    }
    /** How steep it is there: above 0 it goes down to the right. */
    fun slope(along: Float) = (at(along + 3) - at(along - 3)) / 6
}

/** The edges of something that is drawn: those that face [up], those that face [down], and the first there is from above. */
class Edges(val wide: Float, val up: List<Ledge>, val down: List<Ledge>, private val sky: FloatArray, private val step: Float) {
    val high = sky.filterNot(Float::isNaN).minOrNull() ?: 0f
    val long = up.sumOf { it.long.toDouble() }.toFloat()
    val under = down.sumOf { it.long.toDouble() }.toFloat()

    /** Not a number where there is nothing. */
    fun sky(x: Float): Float {
        val i = (x / step).roundToInt()
        return if (i in sky.indices) sky[i] else Float.NaN
    }

    companion object {
        /** How much higher the next place may be for snow to hold on. */
        private const val STEEP = 1.5f

        fun of(shape: Shape, dp: Float): Edges {
            val box = RectF().also { shape.computeBounds(it, false) }
            return of(box.width(), box.height(), dp) {
                translate(-box.left, -box.top)
                drawPath(shape, Paint(Paint.ANTI_ALIAS_FLAG))
            }
        }

        /** Of whatever [draw] draws on so many pixels. It is looked at twice as closely from top to bottom as from side to side. */
        fun of(width: Float, height: Float, dp: Float, draw: Sheet.() -> Unit): Edges {
            if (width < 1 || height < 1) return Edges(1f, emptyList(), emptyList(), FloatArray(0), 1f)
            val step = max((height / 40).coerceIn(.5f * dp, 2 * dp), width / 400)
            val wide = (width / step).roundToInt() + 1
            val tall = (height / step * 2).roundToInt() + 2
            val mask = Bitmap.createBitmap(wide, tall, Bitmap.Config.ARGB_8888)
            Sheet(mask).run {
                scale(1 / step, 2 / step)
                translate(0f, step / 2)
                draw()
            }
            val dots = IntArray(wide * tall).also { mask.getPixels(it, 0, wide, 0, 0, wide, tall) }
            mask.recycle()
            // On something small, even a letter's top is enough.
            val least = (height / dp * .1f).coerceIn(1.4f, 7f) * dp
            val sky = FloatArray(wide) { Float.NaN }

            fun ledges(up: Boolean): List<Ledge> {
                fun solid(x: Int, y: Int) = dots[(if (up) y else tall - 1 - y) * wide + x] ushr 24
                class Run(val from: Int, val tops: MutableList<Float>)
                val open = mutableListOf<Run>()
                val done = mutableListOf<Run>()
                for (x in 0 until wide) {
                    val tops = mutableListOf<Float>()
                    for (y in 1 until tall) if (solid(x, y) >= 128 && solid(x, y - 1) < 128) {
                        // Where between the two it begins.
                        val under = solid(x, y)
                        val over = solid(x, y - 1)
                        tops += (y - (under - 128f) / (under - over).coerceAtLeast(1)) / 2
                    }
                    if (up) tops.firstOrNull()?.let { sky[x] = (it * step - step / 2) / dp }
                    val goes = open.filter { run ->
                        val near = tops.minByOrNull { abs(it - run.tops.last()) }?.takeIf { abs(it - run.tops.last()) < STEEP } ?: return@filter false
                        run.tops += near
                        tops -= near
                        true
                    }.toSet()
                    done += open.filterNot(goes::contains)
                    open.retainAll(goes)
                    tops.mapTo(open) { Run(x, mutableListOf(it)) }
                }
                return (done + open).filter { it.tops.size > 2 && it.tops.size * step >= least }.mapIndexed { i, run ->
                    Ledge(run.from * step / dp, step / dp, FloatArray(run.tops.size) { ((if (up) run.tops[it] else tall / 2f - run.tops[it]) * step - step / 2) / dp }, i * 31 + run.from)
                }
            }
            return Edges(width / dp, ledges(true), ledges(false), sky, step / dp)
        }
    }
}

/** Some [edges] on the screen, [by] times as big. What is [back], behind the subject, can only be hit by what is there, too. */
class Edge(val edges: Edges, val left: Float, val top: Float, val by: Float = 1f, val back: Boolean = false, val large: Float = 1f) {
    /** Where something that moves [aside] by so much for every dp it falls has hit it, if it is at [x] and [y] now. */
    fun hit(x: Float, y: Float, aside: Float): Float {
        val first = top + edges.high * by
        if (y < first) return Float.NaN
        val then = x - (y - first) * aside
        if (then < left - 20 || then > left + edges.wide * by + 20) return Float.NaN
        val at = sky(then)
        return if (y >= at) at else Float.NaN
    }

    fun sky(x: Float) = top + edges.sky((x - left) / by) * by

    /** Somewhere on what faces [up], or down: the place, and how steep it is there. */
    inline fun some(chance: Float, up: Boolean, at: (Float, Float, Float) -> Unit) {
        var along = chance * (if (up) edges.long else edges.under)
        for (ledge in if (up) edges.up else edges.down) {
            if (along <= ledge.long) return at(left + (ledge.left + along) * by, top + ledge.at(along) * by, ledge.slope(along))
            along -= ledge.long
        }
    }
}

/** Everything on the home screen that the weather can touch, in the order it is drawn. */
class Hits {
    val clock = ArrayList<Edge>()
    /** What stands with the clock, and where that is right now. */
    val words = LinkedHashMap<Any, Pair<Edges, () -> Offset?>>()
    private val all = ArrayList<Edge>()

    /** All that can be hit from the front, for this frame. */
    fun front(dp: Float): List<Edge> {
        all.clear()
        clock.filterNotTo(all) { it.back }
        for ((edges, where) in words.values) where()?.let { all += Edge(edges, it.x / dp, it.y / dp, large = .12f) }
        return all
    }
}
