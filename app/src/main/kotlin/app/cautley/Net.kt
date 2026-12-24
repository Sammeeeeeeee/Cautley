package app.cautley

import java.nio.ByteBuffer
import java.util.stream.IntStream
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** [many] pictures of [wide] by [tall], one for each thing to look out for. With the empty edge, every pixel has neighbours. */
class Sheet(val many: Int, val wide: Int, val tall: Int) {
    val row = wide + 2
    private val one = row * (tall + 2)
    val at = FloatArray(many * one)

    /** Where row [y] of picture [i] starts. */
    fun start(i: Int, y: Int) = i * one + (y + 1) * row + 1
    operator fun get(i: Int, x: Int, y: Int) = at[start(i, y) + x]
}

/** A sheet with a formula for its pixels. */
inline fun sheet(many: Int, wide: Int, tall: Int, crossinline of: (i: Int, x: Int, y: Int) -> Float) = Sheet(many, wide, tall).also { to ->
    each(many * tall) {
        val (i, y) = it / tall to it % tall
        val start = to.start(i, y)
        for (x in 0 until wide) to.at[start + x] = of(i, x, y)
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

/** Says how near everything in a photo is. This is Depth Anything V2, the small one. tools/finder.py wrote down what it has learnt. */
class Net(from: ByteBuffer) {
    private val patches = Lens(from, 3 * PATCH * PATCH, WIDTH)
    private val first = from.floats(WIDTH)
    /** What it makes of where in the photo a patch is, on a grid. */
    private val places = Lens(from, PLACES * PLACES, WIDTH, bare = true).let { sheet(WIDTH, PLACES, PLACES) { i, x, y -> it.weight(i, y * PLACES + x) } }
    private val blocks = List(12) { Layer(from) }
    private val even = Even(from)
    private val levels = listOf(48, 96, 192, 384).mapIndexed { i, many -> Level(from, many, i) }
    private val joints = List(4) { Joint(from, it > 0) }
    private val last = listOf(Lens(from, 64, 32, 3), Lens(from, 32, 32, 3), Lens(from, 32, 1))

    /** The [photo] has to be some patches wide and tall. */
    fun run(photo: Sheet): Sheet {
        val wide = photo.wide / PATCH
        val tall = photo.tall / PATCH
        val seen = patches.run(sheet(3 * PATCH * PATCH, wide, tall) { i, x, y -> photo[i / (PATCH * PATCH), x * PATCH + i % PATCH, y * PATCH + i / PATCH % PATCH] })
        val at = places.sized(wide, tall)
        // From here on they are in one row, after one that stands for the whole photo.
        var row = sheet(WIDTH, wide * tall + 1, 1) { i, x, _ -> if (x == 0) first[i] else seen[i, (x - 1) % wide, (x - 1) / wide] + at[i, (x - 1) % wide, (x - 1) / wide] }
        val found = blocks.mapIndexedNotNull { i, block ->
            row = block.run(row)
            // It looks back at what it thought on the way.
            if (i % 3 < 2) null else even.run(row).let { sheet(WIDTH, wide, tall) { i, x, y -> it[i, y * wide + x + 1, 0] } }
        }.zip(levels) { it, level -> level.run(it) }
        var all: Sheet? = null
        joints.forEachIndexed { i, joint ->
            val here = found[3 - i]
            val next = found.getOrNull(2 - i)
            all = joint.run(all, here, next?.wide ?: (here.wide * 2), next?.tall ?: (here.tall * 2))
        }
        return last[2].run(last[1].run(last[0].run(all!!).sized(photo.wide, photo.tall, true)).bent()).bent()
    }

    companion object {
        /** How wide and tall the pieces are that it cuts a photo into. */
        const val PATCH = 14
        const val WIDTH = 384
        private const val PLACES = 37
    }
}

/** Every patch learns from all others, and then thinks for itself. */
private class Layer(from: ByteBuffer) {
    private val one = Even(from)
    private val ask = Lens(from, Net.WIDTH, 3 * Net.WIDTH)
    private val told = Lens(from, Net.WIDTH, Net.WIDTH)
    private val two = Even(from)
    private val wider = Lens(from, Net.WIDTH, 4 * Net.WIDTH)
    private val back = Lens(from, 4 * Net.WIDTH, Net.WIDTH)

    fun run(row: Sheet): Sheet {
        val heard = row + told.run(listen(ask.run(one.run(row))))
        val more = wider.run(two.run(heard))
        // It lets through what is above 0, and a little below.
        return heard + back.run(sheet(more.many, more.wide, 1) { i, x, _ -> more[i, x, 0].let { it / (1 + exp(-it * (1.5976f + .07056f * it * it))) } })
    }

    /** Each asks all others, in six ways at once, and takes in what they say as far as it answers the question. First come the questions, then what each is about, then what it says. */
    private fun listen(all: Sheet): Sheet {
        val n = all.wide
        val to = Sheet(Net.WIDTH, n, 1)
        each(WAYS) { way ->
            val first = way * EACH
            // How much each takes in from another, first one row for each who asks, then one for each who is asked.
            val asked = List(n) { x -> Row(n, List(EACH) { all[first + it, x, 0] / sqrt(EACH.toFloat()) }) }
            asked.add(all.at, List(EACH) { all.start(Net.WIDTH + first + it, 0) })
            val shares = FloatArray(n * n)
            asked.forEachIndexed { x, (line) ->
                val most = line.max()
                for (i in line.indices) line[i] = exp(line[i] - most)
                val sum = line.sum()
                for (i in line.indices) shares[i * n + x] = line[i] / sum
            }
            val told = List(EACH) { i -> Row(n, List(n) { all[2 * Net.WIDTH + first + i, it, 0] }) }
            told.add(shares, List(n) { it * n })
            told.forEachIndexed { i, (line) -> line.copyInto(to.at, to.start(first + i, 0)) }
        }
        return to
    }

    private companion object {
        const val WAYS = 6
        const val EACH = Net.WIDTH / WAYS
    }
}

/** Brings what is known about each patch to the same middle and range, and then to its own. */
private class Even(from: ByteBuffer) {
    private val range = from.floats(Net.WIDTH)
    private val middle = from.floats(Net.WIDTH)

    fun run(row: Sheet): Sheet {
        val means = FloatArray(row.wide)
        val squares = FloatArray(row.wide)
        for (i in 0 until row.many) for (x in means.indices) {
            val it = row[i, x, 0]
            means[x] += it / row.many
            squares[x] += it * it / row.many
        }
        val by = FloatArray(row.wide) { 1 / sqrt(squares[it] - means[it] * means[it] + 1e-6f) }
        return sheet(row.many, row.wide, 1) { i, x, _ -> (row[i, x, 0] - means[x]) * by[x] * range[i] + middle[i] }
    }
}

/** Makes a picture out of the patches again, the finer the earlier it was thought. */
private class Level(from: ByteBuffer, many: Int, i: Int) {
    private val picked = Lens(from, Net.WIDTH, many)
    /** How many pixels it makes out of each, both ways. */
    private val side = if (i == 0) 4 else if (i == 1) 2 else 1
    private val other = if (i < 2) Lens(from, many, many * side * side) else if (i == 3) Lens(from, many, many, 3, 2) else null
    private val narrower = Lens(from, many, 64, 3)

    fun run(seen: Sheet): Sheet {
        val all = picked.run(seen).let { other?.run(it) ?: it }
        return narrower.run(if (side == 1) all else sheet(all.many / side / side, all.wide * side, all.tall * side) { i, x, y -> all[(i * side + y % side) * side + x % side, x / side, y / side] })
    }
}

/** Joins the coarser with the finer. */
private class Joint(from: ByteBuffer, joins: Boolean) {
    private val first = if (joins) Twice(from) else null
    private val then = Twice(from)
    private val end = Lens(from, 64, 64)
    fun run(coarse: Sheet?, fine: Sheet, wide: Int, tall: Int) = end.run(then.run(if (coarse != null && first != null) coarse + first.run(fine) else fine).sized(wide, tall, true))

    private class Twice(from: ByteBuffer) {
        private val one = Lens(from, 64, 64, 3)
        private val two = Lens(from, 64, 64, 3)
        fun run(it: Sheet) = it + two.run(one.run(it.bent()).bent())
    }
}

private operator fun Sheet.plus(other: Sheet) = sheet(many, wide, tall) { i, x, y -> this[i, x, y] + other[i, x, y] }

/** Without what is below 0. */
private fun Sheet.bent() = sheet(many, wide, tall) { i, x, y -> max(this[i, x, y], 0f) }

private fun ByteBuffer.floats(n: Int) = FloatArray(n) { float }

/** Makes [many] pictures out of [of] others: each pixel is a weighted sum of the same one in all of them, and with a [side] of 3 of those around it. If [bare], there are only the weights. */
private class Lens(from: ByteBuffer, of: Int, private val many: Int, private val side: Int = 1, private val stride: Int = 1, bare: Boolean = false) {
    private val each = of * side * side
    private val scale = from.floats(many)
    private val base = if (bare) FloatArray(0) else from.floats(many)
    /** There are millions, so they stay where they were read. */
    private val weights = from.array()
    private val first = from.position().also { from.position(it + many * each) }
    fun weight(i: Int, n: Int) = weights[first + i * each + n] * scale[i]

    fun run(sheet: Sheet): Sheet {
        val to = Sheet(many, (sheet.wide + stride - 1) / stride, (sheet.tall + stride - 1) / stride)
        val spots = List(each) { sheet.start(it / side / side, it / side % side - side / 2) + it % side - side / 2 }
        each((many + TEAM - 1) / TEAM) { team ->
            val first = team * TEAM
            val rows = List(min(TEAM, many - first)) { i -> Row(sheet.wide, List(each) { weight(first + i, it) }) }
            for (y in 0 until to.tall) {
                rows.forEachIndexed { i, (line) -> line.fill(base[first + i]) }
                rows.add(sheet.at, spots, y * stride * sheet.row)
                rows.forEachIndexed { i, (line) ->
                    val start = to.start(first + i, y)
                    for (x in 0 until to.wide) to.at[start + x] = line[x * stride]
                }
            }
        }
        return to
    }

    private companion object {
        /** So many are made at once. */
        const val TEAM = 32
    }
}

/** A row of pixels, and how much of each other row goes into it. */
private class Row(wide: Int, by: List<Float>) {
    private val line = FloatArray(wide)
    val by = FloatArray((by.size + 7) / 8 * 8) { by.getOrElse(it) { 0f } }
    operator fun component1() = line
}

/** Adds to each of these all the rows of [of] that start at [spots], or [down] from there. Only eight are read at a time, as those stay close by until all are done with them. */
private fun List<Row>.add(of: FloatArray, spots: List<Int>, down: Int = 0) {
    val at = IntArray(8)
    for (first in spots.indices step 8) {
        for (i in at.indices) at[i] = spots.getOrElse(first + i) { spots[0] } + down
        for (row in this) eight(row.component1(), of, at, row.by, first)
    }
}

/** Written out like this, the phone can do several pixels at a time. */
private fun eight(line: FloatArray, of: FloatArray, at: IntArray, by: FloatArray, first: Int) {
    val a = at[0]; val b = at[1]; val c = at[2]; val d = at[3]; val e = at[4]; val f = at[5]; val g = at[6]; val h = at[7]
    val k = by[first]; val l = by[first + 1]; val m = by[first + 2]; val n = by[first + 3]; val o = by[first + 4]; val p = by[first + 5]; val q = by[first + 6]; val r = by[first + 7]
    for (x in line.indices) {
        line[x] += of[a + x] * k + of[b + x] * l + of[c + x] * m + of[d + x] * n + of[e + x] * o + of[f + x] * p + of[g + x] * q + of[h + x] * r
    }
}
