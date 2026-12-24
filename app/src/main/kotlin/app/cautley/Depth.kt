package app.cautley

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The figures of the clock that go [behind] part of the photo, by their slots, whether that is seen [out] in front, or [why] not. */
class Depth(val behind: Set<Int> = emptySet(), val out: Boolean = false, val why: String? = null) {
    companion object {
        const val NO_PHOTO = "Choose a wallpaper first"
        const val NO_SUBJECT = "No clear subject in this photo"
        const val APART = "The subject is not near the clock"
        const val HIDES = "The subject would hide the clock"
    }
}

/** How much of a figure may be hidden. If it were more, it comes to the front. */
private const val MOST = .9f
/** What is hidden less than this cannot be seen to be behind anything. */
private const val LEAST = .03f

/** What of the photo [of] stands in [front], and what of the clock goes [behind] it, or [why] nothing does. */
private class Plan(val of: Picture, val front: Subject?, val behind: Set<Int> = emptySet(), val why: String? = null)

@Composable
fun depth(choices: Choices, picture: Picture?, stage: Stage): Depth {
    val context = LocalContext.current
    val finder = remember { Finder(context) }
    // Whoever is about to choose wants to know whether it works.
    val wanted = choices.behind || stage.motion.lookOpen
    val window = choices.window(picture)
    val bare = choices.bare(picture)
    val found by produceState<Plan?>(null, wanted, picture, picture?.subject, picture?.near, window) {
        if (!wanted || picture?.sharp == null) value = null
        else snapshotFlow { Triple(stage.form, stage.size, stage.settled()) to choices.cut(context) }.collectLatest { (at, cut) ->
            val (form, screen, foot) = at
            if (form.places.isEmpty()) return@collectLatest
            val plan = withContext(Dispatchers.Default) { Judge(form, cut, screen, foot.first, foot.second).plan(picture, finder, window) } ?: return@collectLatest
            if (plan.front !== picture.front && picture.front != null && value?.of === picture && value?.front != null) {
                // One goes before the other comes.
                value = Plan(picture, null)
                delay(300)
            }
            picture.front = plan.front
            value = plan
        }
    }
    return remember(found, picture, picture?.search, choices.behind, bare) {
        val plan = found?.takeIf { it.of === picture }
        val out = plan?.front != null && (bare || plan.behind.isNotEmpty())
        val why = when {
            picture?.sharp == null -> Depth.NO_PHOTO
            out -> null
            plan == null -> Depth.NO_SUBJECT.takeIf { picture.search == Search.Nothing }
            else -> plan.why
        }
        if (choices.behind && out) Depth(plan.behind, true) else Depth(why = why)
    }
}

/** Finds out what of a photo a clock can go behind. It is drawn small for that, each figure as the mean of all that may stand there, so that nothing changes with the time. */
private class Judge(form: Form, cut: Cut, private val screen: Size, foot: Offset, by: Float) {
    private val less = WIDE / screen.width
    private val tall = (screen.height * less).roundToInt()
    private val seen = createBitmap(WIDE, tall, Bitmap.Config.ALPHA_8)
    private val canvas = Canvas(seen)

    private fun drawn(draw: Canvas.() -> Unit): IntArray {
        seen.eraseColor(0)
        canvas.draw()
        val bytes = ByteBuffer.allocate(seen.rowBytes * tall).also(seen::copyPixelsToBuffer).array()
        return IntArray(WIDE * tall) { bytes[it / WIDE * seen.rowBytes + it % WIDE].toInt() and 255 }
    }

    /** The ink of each figure that can go behind something. */
    private val figures: Map<Int, IntArray>
    private val all: IntArray

    init {
        val path = Path()
        val small = Matrix().apply { setScale(less, less) }
        val disc = Path().apply { addCircle(0f, -.5f, .5f, Path.Direction.CW) }
        fun hand(hour: Int) = Path().apply {
            addRect(-.05f, -.9f, .05f, -.5f, Path.Direction.CW)
            transform(Matrix().apply { setRotate(hour * 30f, 0f, -.5f) })
        }
        // Small letters, and words that change every second, stay in front.
        figures = form.places.filter { it.says != SPELT && it.shape == null }.associate { mark ->
            val shapes: List<Pair<String, Path?>> = when {
                // The dial is read by its hands, and they go everywhere.
                mark.says == DIAL -> List(12) { DIAL to hand(it) }
                mark.says == SUN || mark.says == MOON -> listOf(SUN to disc)
                mark.says == TENS || mark.says == ONES || mark.says.length == 1 -> List(10) { "$it" to null }
                else -> listOf(mark.says to null)
            }
            val sum = IntArray(WIDE * tall)
            for ((says, shape) in shapes) {
                cut.lay(mark, says, shape, foot + mark.at * by, by, Matrix(), path)
                path.transform(small)
                drawn { drawPath(path, Paint()) }.forEachIndexed { i, ink -> sum[i] += ink }
            }
            mark.slot to sum
        }
        all = IntArray(WIDE * tall) { i -> figures.values.sumOf { it[i] } }
    }

    /** How the [subject] of this photo lies over the screen. */
    private fun lay(subject: Subject, photo: Size) = drawn { drawBitmap(subject.shape, null, small(subject, photo), Paint(Paint.FILTER_BITMAP_FLAG)) }
    private fun small(subject: Subject, photo: Size) = subject.on(screen.width, screen.height, photo).also(Matrix().apply { setScale(less, less) }::mapRect)

    /** How much of each figure this hides. */
    private fun hidden(by: IntArray) = figures.mapValues { (_, ink) -> ink.indices.sumOf { ink[it] * by[it].toDouble() } / 255 / ink.sumOf(Int::toDouble).coerceAtLeast(1.0) }

    /** Null as long as nothing can be said. */
    fun plan(picture: Picture, finder: Finder, window: Boolean): Plan? {
        val sharp = picture.sharp ?: return null
        val photo = Size(sharp.width.toFloat(), sharp.height.toFloat())
        fun with(front: Subject): Plan {
            val hidden = hidden(lay(front, photo))
            val seen = hidden.values.any { it in LEAST..MOST }
            // A window shows the same photo as what is in front of it, so none can come to the front.
            return if (seen && !(window && hidden.values.any { it > MOST })) Plan(picture, front, hidden.filterValues { it <= MOST }.keys)
            else Plan(picture, front, why = if (hidden.values.any { it > MOST }) Depth.HIDES else Depth.APART)
        }
        val sure = picture.subject?.let(::with)
        if (sure != null && sure.why == null) return sure
        val near = picture.near ?: return sure?.takeIf { picture.search != Search.Looking }
        val levels = lay(near, photo)
        val colours = createBitmap(WIDE, tall).let { small ->
            Canvas(small).drawBitmap(sharp.asAndroidBitmap(), null, small(near, photo), Paint(Paint.FILTER_BITMAP_FLAG))
            IntArray(WIDE * tall).also { small.getPixels(it, 0, WIDE, 0, 0, WIDE, tall) }
        }
        val than = level(levels, edges(levels, colours) { all[it] > 0 }, window)
        if (than != null) finder.before(picture, sharp.asAndroidBitmap(), near, than)?.let(::with)?.takeIf { it.why == null }?.let { return it }
        return sure ?: Plan(picture, null, why = if (edges(levels, colours) { true }.any { it != null && it.look > PLAIN }) Depth.APART else Depth.NO_SUBJECT)
    }

    /** Where what is nearer than something ends: how much further it is behind that, how different it [look]s, and whether it is [ground] that comes nearer from top to bottom. */
    private class Edge(val step: Float, val look: Float, val ground: Boolean)

    /** The edge of each level in what is [near], as far as it is [within] something. */
    private inline fun edges(near: IntArray, colours: IntArray, within: (Int) -> Boolean): List<Edge?> {
        val long = IntArray(256)
        val steps = IntArray(256)
        val looks = IntArray(256)
        val grounds = IntArray(256)
        val both = intArrayOf(1, WIDE)
        for (y in 1 until tall - 2) for (x in 1 until WIDE - 2) for (next in both) {
            val i = y * WIDE + x
            if (near[i] == near[i + next] || !within(i) && !within(i + next)) continue
            val look = (0..16 step 8).maxOf { abs((colours[i - next] shr it and 255) - (colours[i + 2 * next] shr it and 255)) }
            for (level in min(near[i], near[i + next]) until max(near[i], near[i + next])) {
                long[level]++
                steps[level] += abs(near[i] - near[i + next])
                looks[level] += look
                if (next == WIDE && near[i] < near[i + next]) grounds[level]++
            }
        }
        return List(256) { if (long[it] == 0) null else Edge(steps[it] / long[it].toFloat(), looks[it] / long[it].toFloat(), it > FAR && grounds[it] > long[it] * .75f) }
    }

    /** From how [near] on the photo should stand in front of the clock: best where that has a clear edge, and is seen to hide about a quarter. */
    private fun level(near: IntArray, edges: List<Edge?>, window: Boolean): Int? {
        val inks = figures.values.map { ink -> DoubleArray(256).also { ink.forEachIndexed { i, much -> it[near[i]] += much.toDouble() } } }
        val whole = inks.sumOf(DoubleArray::sum)
        return (0..255).mapNotNull { level ->
            val edge = edges[level]?.takeIf { it.look > PLAIN || it.ground } ?: return@mapNotNull null
            val hidden = inks.map { it.drop(level + 1).sum() }
            // What would be hidden too much comes to the front, and shows nothing.
            val (few, lot) = hidden.indices.partition { hidden[it] <= MOST * inks[it].sum() }
            val hides = few.sumOf(hidden::get) / whole
            if (hides < .05 || window && lot.isNotEmpty() || hidden.sum() > .8 * whole) return@mapNotNull null
            level to min(edge.step / 8, 1f) * .3 + min(edge.look / 40, 1f) * .3 - abs(hides - .25) * if (hides > .25) .5 else 1.2
        }.maxByOrNull { it.second }?.first
    }

    private companion object {
        /** How wide the screen is drawn to find out. */
        const val WIDE = 135
        /** By how many of 255 steps a colour changes where nothing is to be seen. */
        const val PLAIN = 10
        /** What is further than this may be the sky. */
        const val FAR = 50
    }
}
