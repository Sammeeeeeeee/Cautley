package app.cautley

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The figures of the clock that go [behind] part of the photo, by their slots, whether that is seen [out] in front, or [why] not.
 * There may be more than one place for it, from front to back: for each it says what it takes to [hides] so much, and it is [at] one of them.
 */
class Depth(val behind: Set<Int> = emptySet(), val out: Boolean = false, val why: String? = null, val hides: List<Float> = emptyList(), val at: Int = 0) {
    companion object {
        const val NO_PHOTO = "Choose a wallpaper first"
        const val NO_SUBJECT = "No clear subject in this photo"
        const val NO_PLACE = "Try another layout for this photo"
        const val NO_ROOM = "Not enough memory. Try again later"

        /** What to say when [it] kept us from looking. */
        fun why(it: Throwable) = if (generateSequence(it, Throwable::cause).any { it is OutOfMemoryError }) NO_ROOM else NO_SUBJECT
    }
}

/** As much blur as there is. Each step is twice as much. */
const val BLURS = 4

/** How much of a figure may be hidden. If it were more, it comes to the front, and [WITH] it those of which nearly as much is. */
private const val MOST = .9
private const val WITH = .7

/** Where the clock stands in a photo: behind all that is nearer [than] this. What is further than [far] may be blurred. */
private class Plan(val of: Picture, val depth: Depth, val than: Int = 0, val far: Int = 0)

@Composable
fun depth(choices: Choices, picture: Picture?, stage: Stage): Depth {
    val context = LocalContext.current
    val finder = remember { Finder(context) }
    // Whoever is about to choose wants to know whether it works.
    val wanted = choices.behind || stage.motion.lookOpen
    val window = choices.window(picture)
    val bare = choices.bare(picture)
    val found by produceState<Plan?>(null, wanted, picture, picture?.near, window) {
        val near = picture?.near
        val photo = picture?.sharp?.asAndroidBitmap()
        if (!wanted || near == null || photo == null) value = null
        else snapshotFlow { Triple(stage.form, stage.size, stage.settled()) to choices.cut(context) }.distinctUntilChangedBy { (at, cut) -> listOf(at.first.judged(), at.second, at.third, cut) }.collectLatest { (at, cut) ->
            val (form, screen, foot) = at
            if (form.places.isEmpty()) return@collectLatest
            // Whatever a photo does to this, the home screen has to stay.
            fun <T> tried(what: () -> T) = runCatching(what).onFailure { picture.lost = Depth.why(it) }.getOrNull()
            val judge = withContext(Dispatchers.Default) { tried { Judge(picture, photo, near, window, form, cut, screen, foot.first, foot.second) } } ?: return@collectLatest
            snapshotFlow { choices.hides to choices.blur }.collectLatest { (hides, blur) ->
                val plan = withContext(Dispatchers.Default) { tried { judge.plan(hides) } } ?: return@collectLatest
                val last = picture.front
                // Whoever slides sees at once where that is.
                if (last != null || !plan.depth.out) value = plan
                if (!plan.depth.out || last?.than == plan.than && last.blur == blur) return@collectLatest
                val front = withContext(Dispatchers.Default) { tried {
                    val shape = last?.shape?.takeIf { last.than == plan.than } ?: finder.front(photo, near, plan.than)
                    Front(plan.than, shape, blur, if (blur > 0) finder.far(photo, near, plan.far, blur).asImageBitmap() else null)
                } } ?: return@collectLatest
                value = plan
                picture.show(front)
            }
        }
    }
    return remember(found, picture, picture?.lost, choices.behind, bare) {
        val depth = found?.takeIf { it.of === picture }?.depth
        when {
            picture?.sharp == null -> Depth(why = Depth.NO_PHOTO)
            depth == null -> Depth(why = picture.lost)
            !choices.behind -> Depth(why = depth.why)
            else -> depth
        }
    }
}

/** The figures that can go behind something. Small letters, and words that change every second, stay in front. */
private val Form.solid get() = places.filter { it.says != SPELT && it.shape == null }

/** All a [Judge] sees of them. Any digit is as good as another, so most minutes there is nothing new. */
private fun Form.judged() = solid.map { listOf(it.says.takeIf { says -> says.length > 1 }, it.at, it.size, it.slot, it.turn) }

/** Finds out where in a photo a clock can stand. It is drawn small for that, each figure as the mean of all that may stand there, so that nothing changes with the time. */
private class Judge(private val picture: Picture, private val photo: Bitmap, near: Bitmap, private val window: Boolean, form: Form, cut: Cut, private val screen: Size, foot: Offset, by: Float) {
    private val less = WIDE / screen.width
    private val tall = (screen.height * less).roundToInt()
    private val small = Matrix().apply { setScale(less, less) }
    private val paper = createBitmap(WIDE, tall)
    private val canvas = Canvas(paper)

    private fun drawn(draw: Canvas.() -> Unit): IntArray {
        paper.eraseColor(0)
        canvas.draw()
        return IntArray(WIDE * tall).also { paper.getPixels(it, 0, WIDE, 0, 0, WIDE, tall) }
    }

    /** How something that covers the photo lies over the screen. */
    private fun lay(it: Bitmap) = drawn { drawBitmap(it, null, screen.under(photo).also(small::mapRect), Paint(Paint.FILTER_BITMAP_FLAG)) }

    /** The ink of each figure that can go behind something. */
    private val figures: Map<Int, IntArray>
    private val levels = lay(near).also { for (i in it.indices) it[i] = it[i] and 255 }
    /** A sixth of the photo is no nearer than this. */
    private val sixth = levels.sortedArray()[levels.size / 6]
    private val colours = lay(photo.readable())
    /** How much of each figure is as near as that, or nearer. */
    private val inks: List<DoubleArray>
    private val whole: Double

    init {
        val path = Path()
        val disc = Path().apply { addCircle(0f, -.5f, .5f, Path.Direction.CW) }
        fun hand(hour: Int) = Path().apply {
            addRect(-.05f, -.9f, .05f, -.5f, Path.Direction.CW)
            transform(Matrix().apply { setRotate(hour * 30f, 0f, -.5f) })
        }
        figures = form.solid.associate { mark ->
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
                drawn { drawPath(path, Paint()) }.forEachIndexed { i, ink -> sum[i] += ink ushr 24 }
            }
            mark.slot to sum
        }
        inks = figures.values.map { ink ->
            DoubleArray(257).also {
                ink.forEachIndexed { i, much -> it[levels[i]] += much.toDouble() }
                for (level in 255 downTo 0) it[level] += it[level + 1]
            }
        }
        whole = inks.sumOf { it[0] }
    }

    private val all = edges { true }
    private val edges = IntArray(WIDE * tall) { i -> figures.values.sumOf { it[i] } }.let { ink -> edges { ink[it] > 0 } }

    /** How much is hidden of each figure that stands behind what is nearer than this, and null for those in front. */
    private fun hidden(level: Int): List<Double?> {
        val much = inks.map { it[level + 1] / max(it[0], 1.0) }
        val most = if (much.any { it > MOST }) WITH else MOST
        return much.map { it.takeIf { it <= most } }
    }

    /** Somewhere the clock can stand: behind all that is nearer [than] this, which [hides] so much of it. It is as [good] as its edge, less what gets lost of the clock. */
    private class Spot(val than: Int, val hides: Double, val good: Float) {
        /** From 0 to 1: each step hides so many times more. */
        val deep = (ln((hides + .05) / .1) / ln(9.0)).toFloat()
    }

    private val spots = (0..255).mapNotNull { level ->
        val edge = edges[level]
        val much = hidden(level)
        val hides = much.zip(inks) { it, ink -> (it ?: 0.0) * ink[0] }.sum() / whole
        // A window shows the same photo, so nothing of it can come to the front.
        if (hides >= .05 && inks.sumOf { it[level + 1] } <= .8 * whole && !(window && null in much) && (edge.clear || edge.ground))
            Spot(level, hides, edge.good - .3f * much.map { (((it ?: 0.0) - WITH) * 10).coerceIn(0.0, 1.0) }.average().toFloat())
        else null
    }

    /** The best one that is about so [deep]. The less usual somebody wants it, the more it counts. */
    private fun best(deep: Float) = spots.maxByOrNull { it.good - abs(it.deep - deep) * (.55f + 3.2f * abs(deep - .5f)) }

    /** All that are worth choosing from, from front to back, with what it takes to get there. The usual one is always there. The others have to look different, and about as good. */
    private val choice = buildMap<Spot, Float> {
        val usual = best(.5f) ?: return@buildMap
        for (deep in List(21) { it / 20f }.sortedBy { abs(it - .5f) }) best(deep)?.let { spot ->
            if (spot.good >= usual.good / 2 && keys.none { abs(it.deep - spot.deep) < .13f || abs(it.than - spot.than) < 2 }) put(spot, deep)
        }
    }.toList().sortedByDescending { it.first.than }

    fun plan(hides: Float): Plan {
        val wish = best(hides) ?: return Plan(picture, Depth(why = if (all.any(Edge::clear)) Depth.NO_PLACE else Depth.NO_SUBJECT))
        val at = choice.indices.minBy { abs(choice[it].first.deep - wish.deep) }
        val than = choice[at].first.than
        val behind = figures.keys.zip(hidden(than)).filter { it.second != null }.map { it.first }.toSet()
        // Somebody who leans back stays sharp from head to toe: it starts at the widest gap that has enough behind it to be seen.
        val far = (sixth..than).maxByOrNull { all[it].good + it / 512f } ?: than
        return Plan(picture, Depth(behind, true, null, choice.map { it.second }, at), than, far)
    }

    /** Where what is nearer than something ends: how big the [step] behind it is and how [sudden], how different that [look]s, and whether it is [ground] that comes nearer from top to bottom. */
    private class Edge(val step: Float, val sudden: Float, val look: Float, val ground: Boolean) {
        /** Whether there is something to be seen. */
        val clear get() = look > PLAIN
        /** Best is a wide gap with a clear edge. */
        val good get() = sudden * .4f + min(step / 60, 1f) * .4f + min(look / 40, 1f) * .2f
    }

    /** The edge of each level, as far as it is [within] something. */
    private inline fun edges(within: (Int) -> Boolean): List<Edge> {
        val long = IntArray(256)
        val steps = IntArray(256)
        val sudden = IntArray(256)
        val looks = IntArray(256)
        val grounds = IntArray(256)
        val both = intArrayOf(1, WIDE)
        for (y in 1 until tall - 2) for (x in 1 until WIDE - 2) for (next in both) {
            val i = y * WIDE + x
            val step = abs(levels[i] - levels[i + next])
            if (step == 0 || !within(i) && !within(i + next)) continue
            val look = (0..16 step 8).maxOf { abs((colours[i - next] shr it and 255) - (colours[i + 2 * next] shr it and 255)) }
            for (level in min(levels[i], levels[i + next]) until max(levels[i], levels[i + next])) {
                long[level]++
                steps[level] += step
                sudden[level] += min(step, 12)
                looks[level] += look
                if (next == WIDE && levels[i] < levels[i + next]) grounds[level]++
            }
        }
        return List(256) {
            val n = max(long[it], 1).toFloat()
            Edge(steps[it] / n, sudden[it] / n / 12, looks[it] / n, it > FAR && grounds[it] > n * .75f)
        }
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
