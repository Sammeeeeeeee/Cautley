package app.cautley

import java.nio.ByteBuffer
import java.util.stream.IntStream
import kotlin.math.exp
import kotlin.math.max

/** [many] pictures of [wide] by [tall], one for each thing to look out for. With the empty edge, every pixel has neighbours. */
class Sheet(val many: Int, val wide: Int, val tall: Int) {
    private val row = wide + 2 * EDGE
    private val one = row * (tall + 2 * EDGE)
    val at = FloatArray(many * one)

    /** Where row [y] of picture [i] starts. */
    fun start(i: Int, y: Int) = i * one + (y + EDGE) * row + EDGE
    operator fun get(i: Int, x: Int, y: Int) = at[start(i, y) + x]

    private companion object {
        const val EDGE = 8
    }
}

/** A sheet with a formula for its pixels. */
inline fun sheet(many: Int, wide: Int, tall: Int, crossinline of: (i: Int, x: Int, y: Int) -> Float) = Sheet(many, wide, tall).also { to ->
    each(tall) { y ->
        for (i in 0 until many) {
            val start = to.start(i, y)
            for (x in 0 until wide) to.at[start + x] = of(i, x, y)
        }
    }
}

/** The same pictures at another size, with everything in between filled in. Either their edges meet, or the middles of their [corners]. */
fun Sheet.sized(wide: Int, tall: Int, corners: Boolean = false) = sheet(many, wide, tall) { i, x, y ->
    val u = if (corners) x * (this.wide - 1f) / (wide - 1) else ((x + .5f) * this.wide / wide - .5f).coerceIn(0f, this.wide - 1f)
    val v = if (corners) y * (this.tall - 1f) / (tall - 1) else ((y + .5f) * this.tall / tall - .5f).coerceIn(0f, this.tall - 1f)
    val left = u.toInt()
    val top = v.toInt()
    val right = if (left < this.wide - 1) left + 1 else left
    val bottom = if (top < this.tall - 1) top + 1 else top
    lerp(lerp(this[i, left, top], this[i, right, top], u - left), lerp(this[i, left, bottom], this[i, right, bottom], u - left), v - top)
}

/** Does the [work] for each of [n] things, on all cores. */
fun each(n: Int, work: (Int) -> Unit) = IntStream.range(0, n).parallel().forEach(work)

/** A small neural network: each step makes a sheet out of earlier ones. tools/finder.py wrote them down. */
class Net(from: ByteBuffer) {
    private val steps = List(from.short.toInt()) { Step(from) }

    /** The last step that needs each sheet. */
    private val last = IntArray(steps.size + 1).also { steps.forEachIndexed { i, step -> step.of.forEach { sheet -> it[sheet] = i } } }

    fun run(photo: Sheet): Sheet {
        val made = arrayOfNulls<Sheet>(steps.size + 1)
        made[0] = photo
        steps.forEachIndexed { i, step ->
            made[i + 1] = step.run(step.of.map { made[it]!! })
            for (sheet in step.of) if (last[sheet] == i) made[sheet] = null
        }
        return made.last()!!
    }
}

private class Step(from: ByteBuffer) {
    private val kind = from.get().toInt()
    val of = IntArray(from.get().toInt()) { from.short.toInt() }
    private val lens = if (kind == 0) Lens(from) else null

    fun run(sheets: List<Sheet>): Sheet {
        val a = sheets[0]
        val b = sheets.last()
        return when (kind) {
            0 -> lens!!.run(sheets)
            1 -> sheet(a.many, (a.wide + 1) / 2, (a.tall + 1) / 2) { i, x, y -> max(max(a[i, 2 * x, 2 * y], a[i, 2 * x + 1, 2 * y]), max(a[i, 2 * x, 2 * y + 1], a[i, 2 * x + 1, 2 * y + 1])) }
            2 -> a.sized(b.wide, b.tall)
            3 -> sheet(a.many, 1, 1) { i, _, _ ->
                var sum = 0f
                for (y in 0 until a.tall) for (x in 0 until a.wide) sum += a[i, x, y]
                sum / (a.wide * a.tall)
            }
            // The second is a single pixel, for all of the first.
            4 -> sheet(a.many, a.wide, a.tall) { i, x, y -> a[i, x, y] * b[i, 0, 0] }
            5 -> sheet(a.many, a.wide, a.tall) { i, x, y -> a[i, x, y] + b[i, x, y] }
            6 -> a.sized(a.wide * 2, a.tall * 2, true)
            7 -> a.sized(a.wide * 2, a.tall * 2)
            else -> sheet(a.many, a.wide, a.tall) { i, x, y -> max(a[i, x, y], 0f) }
        }
    }
}

/** The step that does the work: each pixel it makes is a weighted sum of the ones around it, in every picture it is given. */
private class Lens(from: ByteBuffer) {
    private val many = from.short.toInt()
    private val side = from.get().toInt()
    private val stride = from.get().toInt()
    private val spread = from.get().toInt()
    private val before = from.get().toInt()
    /** Whether each picture it makes comes from one picture, not from all. */
    private val alone = from.get().toInt() == 1
    private val bend = from.get().toInt()
    /** How many bytes each weight takes. There are millions, so they stay where they were read. */
    private val size = from.get().toInt()
    private val each = from.short * side * side
    private val scale = FloatArray(many) { from.float }
    private val base = FloatArray(many) { from.float }
    private val weights = from.array()
    private val first = from.position().also { from.position(it + many * each * size) }
    private fun weight(i: Int) = if (size == 1) weights[first + i].toInt() else weights[first + 2 * i].toInt() shl 8 or (weights[first + 2 * i + 1].toInt() and 255)

    fun run(sheets: List<Sheet>): Sheet {
        val wide = sheets[0].wide
        val to = Sheet(many, (wide + stride - 1) / stride, (sheets[0].tall + stride - 1) / stride)
        each(to.tall) { y ->
            val line = FloatArray(wide)
            val spots = IntArray(8)
            val by = FloatArray(8)
            for (i in 0 until many) {
                line.fill(base[i])
                var weight = i * each
                for (sheet in sheets) {
                    var n = 0
                    for (picture in if (alone) i..i else 0 until sheet.many) for (dy in 0 until side) for (dx in 0 until side) {
                        spots[n] = sheet.start(picture, y * stride + dy * spread - before) + dx * spread - before
                        by[n++] = weight(weight++) * scale[i]
                        if (n == 8) {
                            add(line, sheet.at, spots, by)
                            n = 0
                        }
                    }
                    if (n > 0) {
                        spots.fill(spots[0], n)
                        by.fill(0f, n)
                        add(line, sheet.at, spots, by)
                    }
                }
                val start = to.start(i, y)
                for (x in 0 until to.wide) to.at[start + x] = bent(line[x * stride])
            }
        }
        return to
    }

    /** Adds eight weighted rows at once. Written out like this, the phone can do several pixels at a time. */
    private fun add(line: FloatArray, of: FloatArray, at: IntArray, by: FloatArray) {
        val a = at[0]; val b = at[1]; val c = at[2]; val d = at[3]; val e = at[4]; val f = at[5]; val g = at[6]; val h = at[7]
        val k = by[0]; val l = by[1]; val m = by[2]; val n = by[3]; val o = by[4]; val p = by[5]; val q = by[6]; val r = by[7]
        for (x in line.indices) {
            line[x] += of[a + x] * k + of[b + x] * l + of[c + x] * m + of[d + x] * n + of[e + x] * o + of[f + x] * p + of[g + x] * q + of[h + x] * r
        }
    }

    private fun bent(x: Float) = when (bend) {
        1 -> max(x, 0f)
        2 -> x * (x / 6 + .5f).coerceIn(0f, 1f)
        3 -> 1 / (1 + exp(-x))
        4 -> x.coerceIn(0f, 6f)
        else -> x
    }
}
