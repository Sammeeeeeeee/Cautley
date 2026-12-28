package app.cautley

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.preferredFrameRate
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import android.graphics.Canvas as Sheet
import android.graphics.Path as Shape

/** The air over the wallpaper: what the weather in it is, and how long it has been moving. */
class Air {
    private var was by mutableStateOf(Weather())
    private var next by mutableStateOf(Weather())
    /** What it can touch. */
    val hits = Hits()
    private val way = Animatable(1f)
    val now get() = way.value.let { if (it == 1f) next else was.towards(next, it) }
    val calm get() = was == NONE && next == NONE

    /** In seconds. Everything that moves is where it is because of this alone. */
    var time by mutableDoubleStateOf(40.0)
    /** How far the wind has carried what has no weight, in dp. */
    var blown by mutableDoubleStateOf(0.0)
        private set

    /** The wind right now, with its gusts. */
    val blow: Float
        get() {
            val it = now
            val more = (it.gusts - abs(it.wind)).coerceAtLeast(0f)
            val wave = sin(time * .9) * .5 + sin(time * .37 + 1) * .5
            return it.wind + (if (it.wind < 0) -1 else 1) * more * .7f * wave.toFloat().coerceAtLeast(0f)
        }

    /** One weather turns into another. Nobody sees the first. */
    suspend fun turn(to: Weather, slowly: Boolean) {
        if (to == next) return
        was = now
        way.snapTo(0f)
        next = to
        if (slowly) way.animateTo(1f, tween(2600)) else way.snapTo(1f)
        was = next
    }

    fun move(seconds: Float) {
        time += seconds
        blown += blow * 24.0 * seconds
    }

    private companion object { val NONE = Weather() }
}

/** Keeps the forecast fresh and the air moving, as long as there is somebody to see it. */
@Composable
fun Moving(air: Air, visit: Visit, choices: Choices, forecast: Forecast, stage: Stage) {
    LaunchedEffect(forecast) {
        // Switched off, there is nothing to look after but that once.
        snapshotFlow { if (choices.weather) listOf(visit.now, visit.arrivals, choices.place) else null }.collect { forecast.look(System.currentTimeMillis()) }
    }
    LaunchedEffect(air, forecast) {
        snapshotFlow { if (choices.weather) forecast.hours.weather(visit.now / 1000)?.only(choices.kinds) ?: Weather() else Weather() }
            .collectLatest { air.turn(it, moving) }
    }
    LaunchedEffect(air) {
        // Out of sight there are no frames, so it waits.
        snapshotFlow { air.now.moves && moving && !visit.covered && stage.airy > 0 }.collectLatest {
            var last = 0L
            while (it) {
                withFrameNanos { at ->
                    if (last != 0L) air.move(((at - last) / 1e9f).coerceAtMost(.05f))
                    last = at
                }
                // Rain is too fast for anything less. The rest is kinder to the battery.
                delay(if (air.now.run { rain + hail > 0 }) 8 else 25)
            }
        }
    }
}

/** Whether anything may move that nobody has touched. */
val moving get() = !Thrift.on && ValueAnimator.areAnimatorsEnabled()

/** How much of the weather is to be seen: none over a list. */
val Stage.airy get() = 1 - max(paged, smooth(0f, .6f, motion.open))

/** So much of [seed], always the same, from 0 to 1. */
private fun chance(seed: Int, of: Int): Float {
    var n = seed * 374_761_393 + of * 668_265_263
    n = (n xor (n ushr 13)) * 1_274_126_177
    return ((n xor (n ushr 16)) and 0xFFFFFF) / 16_777_216f
}

/** From 0 to 1, rolling along. */
private fun uneven(at: Float, seed: Int) = floor(at).let { lerp(chance(it.toInt(), seed), chance(it.toInt() + 1, seed), smooth(0f, 1f, at - it)) }

/** The first of them that is hit, by where that is. */
private fun List<Edge>.hit(x: Float, y: Float, aside: Float): Float {
    var first = Float.NaN
    for (edge in this) edge.hit(x, y, aside).let { if (!it.isNaN() && !(it >= first)) first = it }
    return first
}

private fun Double.within(range: Float) = this.mod(range.toDouble()).toFloat()
private fun Color.at(alpha: Float) = copy(alpha = alpha.coerceIn(0f, 1f)).toArgb()

private val SNOW = Color(0xFFF8FBFF)
/** Snow in its own shadow. */
private val BLUE = Color(0xFFB9CCE4)
private val RAIN = Color(0xFFDDEBFA)
private val STORM = Color(0xFF2B3A4C)

/** What the sky does behind the clock. What of the photo is in front of the clock is in front of this, too. */
@Composable
fun Far(air: Air, stage: Stage, palette: () -> Palette) {
    if (air.calm) return
    val falls = remember { Falls() }
    Canvas(Modifier.fillMaxSize().preferredFrameRate(60f)) {
        val much = stage.airy
        if (much <= 0 || stage.size.height == 0f) return@Canvas
        val it = air.now
        val dark = palette().dark
        falls.run {
            veil(it.cloud * (if (dark) .5f else .2f) * much, if (dark) Color(0xFF10161F) else Color(0xFF5B6675), air.time * 5 + air.blown * .22, 1.2f, .14f)
            fog(it.fog * much, dark, air)
            flash(it.thunder, much, air, dark)
            rain(it, much, air, dark, null)
            snow(it, much, air, dark, null)
        }
    }
}

/** What comes down in front of the clock. */
@Composable
fun Near(air: Air, stage: Stage, palette: () -> Palette) {
    if (air.calm) return
    val falls = remember { Falls() }
    Canvas(Modifier.fillMaxSize().preferredFrameRate(60f)) {
        val much = stage.airy
        if (much <= 0 || stage.size.height == 0f) return@Canvas
        val it = air.now
        val dark = palette().dark
        falls.run {
            frost(it.frost * much, dark)
            streaks((if (it.falls) 0f else it.blows) * much, air, dark)
            // Whatever is drawn after this lies in front of it, but the dock is hit all the same.
            val clock = air.hits.front(density)
            val dock = edge(stage.glass)
            val front = if (dock == null) clock else clock + dock
            rain(it, much, air, dark, front)
            snow(it, much, air, dark, front)
            hail(it.hail, much, air, dark, clock, dock)
            touch(it, much, air, clock, dark)
        }
    }
}

/** What comes to rest on the dock. */
@Composable
fun Settled(air: Air, stage: Stage) {
    if (air.calm) return
    val falls = remember { Falls() }
    Canvas(Modifier.fillMaxSize().preferredFrameRate(60f)) {
        val much = stage.airy
        if (much <= 0 || stage.size.height == 0f) return@Canvas
        val it = air.now
        val dock = stage.glass
        falls.run {
            beads(it.wet * much, air, dock)
            val edge = edge(dock) ?: return@run
            coat(edge, it, much)
            touch(it, much, air, listOf(edge))
        }
    }
}

/** Draws the weather, and keeps what it needs for that from one frame to the next. */
class Falls {
    private val nib = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val spots = FloatArray(4 * 700)
    private val shape = Shape()
    private val matrix = Matrix()
    private var dock: Pair<Rect, Edge>? = null
    private var ferns: Pair<Pair<Float, Float>, Shape>? = null
    private var bolt: Pair<Int, Shape>? = null

    /** All that is alike goes to the graphics chip at once. */
    private fun DrawScope.dots(count: Int, wide: Float, colour: Int) {
        if (count == 0) return
        nib.style = Paint.Style.STROKE
        nib.strokeWidth = wide
        nib.color = colour
        drawContext.canvas.nativeCanvas.drawPoints(spots, 0, count * 2, nib)
    }

    private fun DrawScope.lines(count: Int, wide: Float, colour: Int) {
        if (count == 0) return
        nib.style = Paint.Style.STROKE
        nib.strokeWidth = wide
        nib.color = colour
        drawContext.canvas.nativeCanvas.drawLines(spots, 0, count * 4, nib)
    }

    /** Clouds or fog going by: from [clear], where there is none of it, to all of it. */
    fun DrawScope.veil(much: Float, colour: Color, moved: Double, big: Float, clear: Float, from: Float = 0f) {
        if (much <= .004f) return
        val by = size.height * big / WISPS
        matrix.setScale(by, by * .62f)
        matrix.postTranslate((moved * density).within(WISPS * by), -size.height * .1f * big)
        wisps.setLocalMatrix(matrix)
        brush.shader = wisps
        brush.colorFilter = PorterDuffColorFilter(colour.toArgb(), PorterDuff.Mode.SRC_IN)
        brush.alpha = (much.coerceAtMost(1f) * 255).roundToInt()
        drawContext.canvas.nativeCanvas.drawRect(0f, from, size.width, size.height, brush)
        brush.shader = null
        brush.colorFilter = null
        brush.alpha = 255
        // Between the clouds there is less light, too.
        if (clear > 0) drawRect(colour, alpha = (much * clear * 2).coerceAtMost(1f))
    }

    /** It never gets as thick as it can be outside: the clock has to be read. */
    fun DrawScope.fog(much: Float, dark: Boolean, air: Air) {
        if (much <= .004f) return
        val colour = if (dark) Color(0xFF9FACB9) else Color(0xFFF4F7FA)
        val most = if (dark) .5f else .72f
        veil(much * most * 1.1f, colour, air.time * 7 + air.blown * .3, 1.1f, .1f)
        veil(much * most * .8f, colour, -air.time * 4 + air.blown * .16 + 300, 1.8f, 0f)
    }

    fun DrawScope.rain(it: Weather, much: Float, air: Air, dark: Boolean, front: List<Edge>?) {
        val near = front != null
        val wide = size.width / density
        val tall = size.height / density
        val colour = if (dark) RAIN else STORM
        val blow = air.blow
        /** So [many] drops this [long], this [fast] in dp a second. */
        fun fall(many: Int, long: Float, fast: Float, thick: Float, alpha: Float, seed: Int) {
            val lean = blow * (if (near) 24 else 16)
            val room = wide + 80
            var count = 0
            for (i in 0 until min(many, spots.size / 4)) {
                val own = lerp(.8f, 1.25f, chance(i, seed))
                val y = (chance(i, seed + 1) * (tall + long) + air.time * fast * own).within(tall + 2 * long) - long
                // It has come all this way with the wind, so where it is lower it is further along.
                val x = (chance(i, seed + 2) * room + air.blown * .4 + (y * lean / (fast * own)).toDouble()).within(room) - 40
                val tail = long * lerp(.7f, 1.2f, chance(i, seed + 3))
                val aside = lean / (fast * own)
                // Some come down before the clock and pass it. The rest end where they hit something.
                val hit = if (front == null || chance(i, seed + 4) > HITS) Float.NaN else front.hit(x, y, aside)
                if (y - tail > hit) continue
                val end = if (hit.isNaN()) y else hit
                spots[4 * count] = (x - (y - end) * aside) * density
                spots[4 * count + 1] = end * density
                spots[4 * count + 2] = (x - tail * aside) * density
                spots[4 * count++ + 3] = (y - tail) * density
            }
            lines(count, thick * density, colour.at(alpha * much))
        }
        val area = (wide * tall / 280_000).coerceIn(.6f, 3f)
        if (it.rain > 0) {
            val r = it.rain
            if (near) {
                fall((lerp(5f, 120f, r) * area).roundToInt(), lerp(15f, 40f, r), lerp(620f, 1050f, r), lerp(.9f, 1.5f, r), lerp(.3f, .42f, r), 11)
                fall((lerp(0f, 26f, r) * area).roundToInt(), lerp(24f, 62f, r), lerp(800f, 1300f, r), 2.1f, .2f, 21)
            } else {
                // In a downpour the distance goes grey.
                drawRect(colour, alpha = smooth(.45f, 1f, r) * (if (dark) .13f else .16f) * much)
                fall((lerp(24f, 330f, r) * area).roundToInt(), lerp(8f, 19f, r), lerp(420f, 700f, r), .8f, lerp(.24f, .34f, r), 31)
            }
        }
        if (it.drizzle > 0) fall((lerp(30f, if (near) 130f else 300f, it.drizzle) * area).roundToInt(), if (near) 6f else 4f, if (near) 250f else 180f, if (near) .9f else .7f, if (near) .34f else .28f, if (near) 41 else 51)
    }

    fun DrawScope.snow(it: Weather, much: Float, air: Air, dark: Boolean, front: List<Edge>?) {
        val near = front != null
        val wide = size.width / density
        val tall = size.height / density
        val area = (wide * tall / 280_000).coerceIn(.6f, 3f)
        /** So [many] flakes this [big], each with its own way of coming down. */
        fun fall(many: Int, big: Float, fast: Float, carried: Float, sway: Float, alpha: Float, seed: Int) {
            val room = wide + 40
            // Driven hard enough, a flake is a streak.
            val driven = smooth(8f, 18f, abs(air.blow))
            var all = 0
            for (i in 0 until min(many, spots.size / 4)) {
                val own = lerp(.75f, 1.3f, chance(i, seed))
                val turn = chance(i, seed + 3) * 2 * PI
                val y = (chance(i, seed + 1) * (tall + 20) + air.time * fast * own).within(tall + 20) - 10
                /** Where it was so many seconds ago. */
                fun x(ago: Double): Float {
                    val time = air.time - ago
                    return (chance(i, seed + 2) * room + (air.blown - air.blow * 24 * ago) * carried * own + sway * (sin(time * lerp(.5f, 1.3f, own - .3f) + turn) + .4 * sin(time * 1.9 + 2 * turn))).within(room) - 20
                }
                val x = x(.0)
                // Most of them stay where they land.
                if (front != null && chance(i, seed + 4) < HITS && front.any { edge ->
                        val top = edge.top + edge.edges.high * edge.by
                        y > top && y > edge.sky(x((y - top) / (fast * own).toDouble()))
                    }) continue
                if (driven == 0f) {
                    spots[2 * all] = x * density
                    spots[2 * all++ + 1] = y * density
                    continue
                }
                spots[4 * all] = x * density
                spots[4 * all + 1] = y * density
                spots[4 * all + 2] = (x - air.blow * 24 * carried * own * .024f * driven) * density
                spots[4 * all++ + 3] = (y - fast * own * .024f * driven) * density
            }
            if (driven > 0) {
                if (!dark) lines(all, (big * lerp(1f, .8f, driven) + 1.6f) * density, STORM.at(alpha * .2f * much))
                return lines(all, big * lerp(1f, .8f, driven) * density, SNOW.at(alpha * lerp(1f, .8f, driven) * much))
            }
            // On something light only its shadow shows.
            if (!dark) dots(all, (big + 1.6f) * density, STORM.at(alpha * .22f * much))
            dots(all, big * density, SNOW.at(alpha * much))
        }
        if (it.snow > 0) {
            val s = it.snow
            val large = lerp(.85f, 1.25f, s)
            fun many(least: Float, most: Float) = (lerp(least, most, s) * area).roundToInt()
            if (near) {
                fall(many(8f, 120f), 3.4f * large, 52f, .85f, 9f, .92f, 101)
                fall(many(3f, 50f), 5.2f * large, 68f, 1f, 13f, .95f, 111)
                // So close that it is out of focus.
                val close = many(1f, 13f)
                for (i in 0 until close) {
                    val own = lerp(.8f, 1.3f, chance(i, 121))
                    val r = lerp(9f, 16f, chance(i, 122)) * large
                    val y = (chance(i, 123) * tall + air.time * 96 * own).within(tall + 60) - 30
                    val x = (chance(i, 124) * wide + air.blown * 1.3 * own + 20 * sin(air.time * .6 + i)).within(wide + 80) - 40
                    blur(x * density, y * density, r * density, (if (dark) SNOW else Color.White), .42f * much)
                }
            } else {
                drawRect(if (dark) BLUE else SNOW, alpha = smooth(.4f, 1f, s) * .16f * much)
                fall(many(40f, 330f), 1.5f * large, 26f, .5f, 4f, .6f, 131)
                fall(many(18f, 190f), 2.3f * large, 38f, .65f, 6f, .78f, 141)
            }
        }
        if (it.grains > 0) fall((lerp(20f, 170f, it.grains) * area).roundToInt(), if (near) 1.9f else 1.3f, if (near) 150f else 105f, .5f, 1f, if (near) .9f else .6f, if (near) 151 else 161)
    }

    /** Falls as far as the first thing in its way, and bounces off that. Some fall before it all, as far as the dock. */
    fun DrawScope.hail(much: Float, shown: Float, air: Air, dark: Boolean, clock: List<Edge>, dock: Edge?) {
        if (much <= 0) return
        val tall = size.height / density
        val all = lerp(16f, 95f, much).roundToInt()
        for (sized in 0..1) {
            var count = 0
            for (i in sized until all step 2) {
                val every = lerp(2.1f, 3.2f, chance(i, 171))
                val time = air.time + chance(i, 172) * every
                val turn = floor(time / every).toInt()
                // Until it comes down this is less than nothing.
                val since = (time - turn * every).toFloat() - every + HOP
                val x = chance(i * 7919 + turn, 175) * size.width / density
                val foot = (dock?.sky(x) ?: Float.NaN).let { if (it.isNaN()) tall + 20 else it }
                var end = foot
                var slope = 0f
                if (chance(i * 7919 + turn, 176) < HITS + .15f) for (edge in clock) {
                    val top = edge.sky(x)
                    if (top >= end || top.isNaN()) continue
                    end = top
                    slope = (edge.sky(x + 3) - edge.sky(x - 3)).let { if (it.isNaN()) 0f else (it / 6).coerceIn(-1.5f, 1.5f) }
                }
                if (since <= 0) {
                    val y = end + since * HARD
                    if (y < -20) continue
                    spots[2 * count] = (x + since * air.blow * 9) * density
                    spots[2 * count++ + 1] = (y - 2) * density
                } else {
                    // Up, away from the slope, and down past it all.
                    val y = end - 2 - lerp(90f, 210f, chance(i, 174)) * (1 - .4f * abs(slope).coerceAtMost(1f)) * since + 560 * since * since
                    if (y > foot && since > .1f) continue
                    spots[2 * count] = (x + ((chance(i, 173) - .5f) * 80 + slope * 90 + air.blow * 3) * since) * density
                    spots[2 * count++ + 1] = y * density
                }
            }
            val wide = (if (sized == 0) 3.6f else 5.6f) * lerp(.8f, 1.25f, much) * density
            dots(count, wide + 1.6f * density, STORM.at((if (dark) .2f else .4f) * shown))
            dots(count, wide, Color(0xFFEFF6FC).at(shown))
        }
    }

    /** What rain does to [edges]: drops burst on what faces up, and gather and fall from what faces down. */
    fun DrawScope.touch(it: Weather, much: Float, air: Air, edges: List<Edge>, dark: Boolean = true) {
        val hard = max(it.rain, it.drizzle * .3f)
        // Standing still, it would hang in the air where something was.
        if (edges.isEmpty() || hard <= 0 && it.wet <= 0 || !moving) return
        val colour = if (dark) RAIN else STORM
        var count = 0
        fun burst(edge: Edge, number: Int, seeded: Int) {
            val every = lerp(.45f, .9f, chance(seeded, 181))
            val all = air.time + chance(seeded, 182) * every
            val turn = floor(all / every).toInt()
            val t = ((all - turn * every) / .3).toFloat()
            if (t > 1 || count + 3 > spots.size / 2 || number < 0) return
            val seed = seeded * 7919 + turn
            edge.some(chance(seed, 183), true) { x, y, slope ->
                for (side in -1..1) {
                    val far = side * lerp(3f, 9f, chance(seed, 184 + side)) + air.blow * .5f + slope.coerceIn(-1.5f, 1.5f) * 7
                    val high = lerp(4f, 14f, chance(seed, 187 + side)) * lerp(.7f, 1.4f, hard)
                    spots[2 * count] = (x + far * t) * density
                    spots[2 * count++ + 1] = (y + 1 - 4 * t * (1 - t) * high + slope.coerceIn(-1.5f, 1.5f) * 7 * t) * density
                }
            }
        }
        if (hard > 0) for ((k, edge) in edges.withIndex()) {
            val long = edge.edges.long * edge.by
            // As many to the dp, however long it is.
            val many = long * lerp(.02f, .16f, hard) + chance(k, 180)
            for (i in 0 until many.toInt()) burst(edge, i, k * 997 + i)
        }
        dots(count, 1.8f * density, colour.at(.85f * much))

        count = 0
        for ((k, edge) in edges.withIndex()) {
            val under = edge.edges.under * edge.by
            for (i in 0 until (under * lerp(.004f, .02f, it.wet) * it.wet.pow(.3f) + chance(k, 190) * .8f).toInt()) {
                val seeded = k * 991 + i
                val every = lerp(1.7f, 5f, chance(seeded, 197))
                val all = air.time + chance(seeded, 198) * every
                val turn = floor(all / every).toInt()
                val since = (all - turn * every).toFloat() - every * .6f
                if (since > .55f || count >= spots.size / 2) continue
                edge.some(chance(seeded * 7919 + turn, 199), false) { x, y, _ ->
                    spots[2 * count] = x * density
                    // It grows as it hangs there.
                    spots[2 * count++ + 1] = (y + (if (since < 0) smooth(-every * .6f, 0f, since) * 2.4f - .6f else 1.8f + 420 * since * since)) * density
                }
            }
        }
        dots(count, 2.3f * density, colour.at(.8f * much * smooth(0f, .15f, it.wet)))
    }

    /** Drops on the glass, which sit there until they are too heavy. */
    fun DrawScope.beads(much: Float, air: Air, dock: Rect) {
        if (much <= .01f) return
        val round = min(dock.height / 2, 38 * density)
        val count = (lerp(8f, 46f, much) * dock.width / (330 * density)).roundToInt()
        for (i in 0 until count) {
            val every = lerp(9f, 26f, chance(i, 191))
            val all = air.time + chance(i, 192) * every
            val turn = floor(all / every).toInt()
            val t = ((all - turn * every) / every).toFloat()
            val seed = i * 7919 + turn
            val heavy = chance(seed, 193) < .2f + .4f * much
            val r = lerp(1.3f, if (heavy) 4f else 2.7f, chance(seed, 194)) * density * smooth(0f, .3f, t)
            val x = lerp(dock.left + round * .35f, dock.right - round * .35f, chance(seed, 195))
            // The ends are round, so there is less room.
            val in_ = (min(x - dock.left, dock.right - x) / round).coerceAtMost(1f)
            val edge = round * (1 - sqrt(1 - (1 - in_).pow(2))) + 3 * density
            val from = lerp(dock.top + edge, dock.bottom - edge, chance(seed, 196))
            val slid = if (heavy) smooth(.72f, 1f, t) else 0f
            val y = lerp(from, dock.bottom - edge, slid * slid)
            val alpha = much.pow(.4f) * (1 - smooth(if (heavy) .97f else .9f, 1f, t))
            if (y - from > r) {
                nib.style = Paint.Style.STROKE
                nib.strokeWidth = r * .9f
                nib.color = Color.White.at(.13f * alpha)
                drawContext.canvas.nativeCanvas.drawLine(x, from, x, y, nib)
            }
            brush.alpha = (alpha * 255).roundToInt()
            drawContext.canvas.nativeCanvas.drawBitmap(bead, null, RectF(x - r, y - r * lerp(1.08f, 1.35f, slid), x + r, y + r * 1.08f), brush)
            brush.alpha = 255
        }
    }

    /** Hang from whatever faces down. */
    private fun DrawScope.icicles(edge: Edge, much: Float) {
        if (much <= .01f) return
        shape.rewind()
        val most = lerp(2f, 24f, edge.large)
        for (ledge in edge.edges.down) {
            var along = 1f
            var i = ledge.seed * 41
            while (along * edge.by < ledge.long * edge.by - 3) {
                val wide = lerp(4f, 9f, chance(i, 201)) * lerp(.5f, 1f, edge.large)
                val at = along + wide / 2 / edge.by
                // Not from where it would run off.
                val steep = abs(ledge.slope(at))
                val long = lerp(.12f, 1f, chance(i, 202).pow(2)) * most * much * (1 - steep).coerceAtLeast(0f)
                if (at < ledge.long && long > .8f) {
                    val x = (edge.left + (ledge.left + at) * edge.by) * density
                    val y = (edge.top + ledge.at(at) * edge.by - 1) * density
                    val w = wide / 2 * density
                    val l = (long + 1) * density
                    val lean = ledge.slope(at) * w
                    shape.moveTo(x - w, y - lean)
                    shape.cubicTo(x - w * .4f, y + l * .1f, x - w * .32f, y + l * .8f, x, y + l)
                    shape.cubicTo(x + w * .32f, y + l * .8f, x + w * .4f, y + l * .1f, x + w, y + lean)
                    shape.close()
                }
                along += wide / edge.by * lerp(.8f, 3.6f, chance(i++, 203).pow(2))
            }
        }
        brush.style = Paint.Style.FILL
        brush.color = Color(0xFFD2E6F7).at(.82f * much)
        drawContext.canvas.nativeCanvas.drawPath(shape, brush)
        nib.style = Paint.Style.STROKE
        nib.strokeWidth = .6f * density
        nib.color = Color.White.at(.7f * much)
        drawContext.canvas.nativeCanvas.drawPath(shape, nib)
        brush.color = -0x1000000
    }

    /** The edges of the [dock], for as long as it stays where it is. */
    fun DrawScope.edge(dock: Rect): Edge? {
        if (dock.width < 60 * density) return null
        this@Falls.dock?.let { (was, edge) -> if (was == dock) return edge }
        val round = min(dock.height / 2, 38 * density) / density
        val wide = dock.width / density
        val from = round * .42f
        fun ledge(up: Boolean) = Ledge(from, 2f, FloatArray(((wide - 2 * from) / 2).toInt() + 1) {
            val x = from + 2 * it
            val out = (round - min(x, wide - x)).coerceAtLeast(0f)
            val in_ = round - sqrt(round * round - out * out)
            if (up) in_ else dock.height / density - in_
        }, 5)
        val top = ledge(true)
        val sky = FloatArray((wide / 2).toInt() + 1) { val x = 2f * it; if (x in from..wide - from) top.at(x - from) else Float.NaN }
        return Edge(Edges(wide, listOf(top), listOf(ledge(false)), sky, 2f), dock.left / density, dock.top / density).also { this@Falls.dock = dock to it }
    }

    /**
     * Whatever lies on an [edge]: snow, frost, or ice.
     * It is soft at both ends, uneven, and hangs over a little. On something large there is more room for it.
     */
    fun DrawScope.coat(edge: Edge, it: Weather, much: Float) {
        icicles(edge, it.ice * much)
        val snow = it.lying
        val deep = max(max(snow * 13 * edge.large, it.frost * 2f * edge.large.pow(.4f)), it.ice * 2.6f * edge.large.pow(.4f))
        if (deep < .3f || much <= 0) return
        shape.rewind()
        for (ledge in edge.edges.up) {
            val last = ledge.tops.size - 1
            val whole = ledge.long * edge.by
            val high = min(deep, whole * .3f)
            val soft = min(high * 1.5f + 2 * edge.large.pow(.5f), whole / 2)
            fun x(i: Int) = (edge.left + (ledge.left + i * ledge.step) * edge.by) * density
            fun steep(i: Int) = abs(ledge.tops[min(i + 1, last)] - ledge.tops[max(i - 1, 0)]) / (2 * ledge.step)
            fun lies(i: Int): Float {
                val along = i * ledge.step * edge.by
                val end = (min(along, whole - along) / soft).coerceIn(0f, 1f)
                val lump = .5f + .36f * uneven(along / 31, ledge.seed) + .2f * uneven(along / 11, ledge.seed + 1)
                return high * sqrt(1 - (1 - end).pow(2)) * lump * (1 - .55f * steep(i).coerceAtMost(1f))
            }
            fun y(i: Int) = (edge.top + ledge.tops[i] * edge.by) * density
            shape.moveTo(x(0), y(0))
            for (i in 1..last) shape.lineTo(x(i), y(i) - lies(i) * density)
            for (i in last downTo 0) {
                val hangs = lies(i) * .36f * uneven(i * ledge.step * edge.by / 15, ledge.seed + 2)
                shape.lineTo(x(i), y(i) + (hangs + (.5f + 1.6f * steep(i).coerceAtMost(1.5f)) * edge.large.pow(.5f)) * density)
            }
            shape.close()
        }
        val canvas = drawContext.canvas.nativeCanvas
        brush.style = Paint.Style.FILL
        val icy = smooth(0f, .4f, it.ice) * (1 - smooth(0f, .3f, snow))
        brush.color = lerp(BLUE, Color(0xFFA9CDEB), icy).at(lerp(1f, .7f, icy) * much)
        canvas.drawPath(shape, brush)
        // The light comes from above.
        val lit = (deep * .22f).coerceAtMost(2.4f) * density
        canvas.save()
        canvas.clipPath(shape)
        canvas.translate(0f, -lit)
        brush.color = SNOW.at(lerp(1f, .75f, icy) * much)
        canvas.drawPath(shape, brush)
        canvas.restore()
        brush.color = -0x1000000
    }

    /** Grows in from the corners. */
    fun DrawScope.frost(much: Float, dark: Boolean) {
        if (much <= .01f) return
        val all = ferns?.takeIf { it.first == size.width to size.height }?.second ?: ferns(size.width, size.height, density).also { ferns = (size.width to size.height) to it }
        val canvas = drawContext.canvas.nativeCanvas
        val colour = if (dark) Color(0xFFE6F2FF) else Color(0xFF7FA2C4)
        for ((x, y) in listOf(0f to 0f, size.width to 0f, 0f to size.height, size.width to size.height)) {
            val r = lerp(70f, 210f, much) * density
            brush.shader = RadialGradient(x, y, r * 1.1f, intArrayOf(colour.at(.38f * much), colour.at(.16f * much), colour.at(0f)), null, Shader.TileMode.CLAMP)
            canvas.drawCircle(x, y, r * 1.1f, brush)
            brush.shader = null
            nib.shader = RadialGradient(x, y, r, intArrayOf(colour.at(.95f), colour.at(.7f), colour.at(0f)), null, Shader.TileMode.CLAMP)
            nib.style = Paint.Style.STROKE
            nib.strokeWidth = .9f * density
            canvas.save()
            canvas.clipRect(if (x == 0f) 0f else size.width / 2, if (y == 0f) 0f else size.height / 2, if (x == 0f) size.width / 2 else size.width, if (y == 0f) size.height / 2 else size.height)
            canvas.drawPath(all, nib)
            canvas.restore()
        }
        nib.shader = null
    }

    private fun ferns(wide: Float, tall: Float, dp: Float) = Shape().apply {
        fun grow(x: Float, y: Float, way: Float, long: Float, seed: Int, deep: Int) {
            var (px, py) = x to y
            var turn = way
            val steps = 9
            moveTo(px, py)
            for (i in 1..steps) {
                turn += (chance(seed, i) - .5f) * .22f
                px += sin(turn) * long / steps
                py -= sin(turn + PI.toFloat() / 2) * long / steps
                lineTo(px, py)
                if (deep > 0 && i < steps) {
                    for (side in listOf(-1, 1)) grow(px, py, turn + side * 1.02f, long * .36f * (1 - i / (steps + 1f)) * lerp(.7f, 1.2f, chance(seed, 20 + i + side)), seed * 31 + i * side + 7, deep - 1)
                    moveTo(px, py)
                }
            }
        }
        for (corner in 0..3) for (i in 0..8) {
            val right = corner % 2 == 1
            val low = corner > 1
            val seed = corner * 100 + i
            // Some from the side, some from above or below, always inwards.
            val along = lerp(0f, 120f, chance(seed, 1)) * dp
            val side = i % 2 == 0
            val x = if (side) 0f else along
            val y = if (side) along else 0f
            val way = lerp(.25f, 1.3f, chance(seed, 2))
            grow(
                if (right) wide - x else x, if (low) tall - y else y,
                (if (low) way else PI.toFloat() - way) * (if (right) -1 else 1), lerp(60f, 150f, chance(seed, 3)) * dp, seed, 2,
            )
        }
    }

    /** Lights up the sky, and now and then there is a bolt. Never more than two flashes a second. */
    fun DrawScope.flash(much: Float, shown: Float, air: Air, dark: Boolean) {
        if (much <= 0) return
        val every = lerp(15f, 5.5f, much)
        val turn = floor(air.time / every).toInt()
        val since = (air.time - turn * every).toFloat() - chance(turn, 211) * every * .6f
        if (since < 0) return
        fun lit(after: Float, fades: Float) = if (since < after) 0f else exp(-(since - after) / fades) * smooth(0f, .05f, since - after)
        val light = max(lit(0f, .16f), lit(.55f, .3f) * .7f)
        if (light < .01f) return
        drawRect(if (dark) Color(0xFFD9E4FF) else Color.White, alpha = light * lerp(.22f, .5f, much) * shown)
        if (chance(turn, 212) > .35f + .5f * much) return
        val at = bolt?.takeIf { it.first == turn }?.second ?: Shape().apply { strike(turn, size, density) }.also { bolt = turn to it }
        val canvas = drawContext.canvas.nativeCanvas
        val colour = if (dark) Color(0xFFF2F5FF) else Color(0xFF6A7FE0)
        nib.style = Paint.Style.STROKE
        for ((wide, alpha) in listOf(14f to .1f, 6f to .22f, 1.9f to 1f)) {
            nib.strokeWidth = wide * density
            nib.color = colour.at(alpha * light * shown)
            canvas.drawPath(at, nib)
        }
    }

    private fun Shape.strike(seed: Int, size: Size, dp: Float) {
        fun go(x: Float, y: Float, way: Float, long: Float, own: Int, deep: Int) {
            moveTo(x, y)
            var (px, py) = x to y
            val steps = (long / (15 * dp)).toInt().coerceAtLeast(3)
            for (i in 1..steps) {
                px += (way + (chance(own, i) - .5f) * 2.3f) * long / steps * .8f
                py += long / steps * lerp(.7f, 1.3f, chance(own, i + 50))
                lineTo(px, py)
                if (deep > 0 && chance(own, i + 100) < .16f) {
                    go(px, py, way + (if (chance(own, i + 150) < .5f) -1 else 1) * .8f, long * .3f, own * 31 + i, deep - 1)
                    moveTo(px, py)
                }
            }
        }
        go(size.width * lerp(.15f, .85f, chance(seed, 213)), 0f, (chance(seed, 214) - .5f) * .5f, size.height * lerp(.45f, .68f, chance(seed, 215)), seed + 9, 2)
    }

    /** Wind with nothing in it. */
    fun DrawScope.streaks(much: Float, air: Air, dark: Boolean) {
        if (much <= .01f) return
        val canvas = drawContext.canvas.nativeCanvas
        val way = if (air.now.wind < 0) -1 else 1
        for (i in 0 until lerp(4f, 16f, much).roundToInt()) {
            val every = lerp(3.4f, 1.5f, much) * lerp(.8f, 1.4f, chance(i, 221))
            val all = air.time + chance(i, 222) * every
            val turn = floor(all / every).toInt()
            val t = ((all - turn * every) / every).toFloat() / .6f
            if (t > 1) continue
            val seed = i * 7919 + turn
            val long = size.width * lerp(.35f, .8f, chance(seed, 223))
            val y = size.height * lerp(.06f, .8f, chance(seed, 224))
            val head = lerp(-.1f, 1.1f, t) * (size.width + long)
            val high = lerp(8f, 22f, chance(seed, 225)) * density
            shape.rewind()
            for (step in 0..24) {
                val x = head - long * step / 24
                val at = y + high * sin(x / size.width * 4.2f + seed)
                if (step == 0) shape.moveTo(if (way > 0) x else size.width - x, at) else shape.lineTo(if (way > 0) x else size.width - x, at)
            }
            val colour = if (dark) Color.White else STORM
            val (from, to) = if (way > 0) head - long to head else size.width - head + long to size.width - head
            nib.shader = LinearGradient(from, 0f, to, 0f, intArrayOf(colour.at(0f), colour.at(lerp(.26f, .55f, much) * sin(t * PI.toFloat())), colour.at(0f)), floatArrayOf(0f, .8f, 1f), Shader.TileMode.CLAMP)
            nib.style = Paint.Style.STROKE
            nib.strokeWidth = lerp(1f, 1.8f, chance(seed, 226)) * density
            nib.color = -0x1000000
            canvas.drawPath(shape, nib)
        }
        nib.shader = null
    }

    private fun DrawScope.blur(x: Float, y: Float, r: Float, colour: Color, alpha: Float) {
        brush.colorFilter = PorterDuffColorFilter(colour.toArgb(), PorterDuff.Mode.SRC_IN)
        brush.alpha = (alpha * 255).roundToInt()
        drawContext.canvas.nativeCanvas.drawBitmap(soft, null, RectF(x - r, y - r, x + r, y + r), brush)
        brush.colorFilter = null
        brush.alpha = 255
    }

    private companion object {
        /** How fast hail falls, in dp a second, and how long it takes to bounce. */
        const val HARD = 820f
        const val HOP = 1.1f
        /** How much of what comes down in front of the clock does not pass it. */
        const val HITS = .6f
        const val WISPS = 128

        val soft: Bitmap by lazy {
            Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).also {
                Sheet(it).drawCircle(24f, 24f, 24f, Paint().apply { shader = RadialGradient(24f, 24f, 24f, intArrayOf(-1, 0xB0FFFFFF.toInt(), 0x38FFFFFF, 0x00FFFFFF), floatArrayOf(0f, .35f, .7f, 1f), Shader.TileMode.CLAMP) })
            }
        }

        /** A drop turns what is behind it upside down: dark above and light below, with the light itself at the top. */
        val bead: Bitmap by lazy {
            Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).also {
                val all = Paint(Paint.ANTI_ALIAS_FLAG)
                Sheet(it).run {
                    all.shader = LinearGradient(0f, 4f, 0f, 60f, intArrayOf(0x66101820, 0x18FFFFFF, 0x9CFFFFFF.toInt()), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
                    drawCircle(32f, 32f, 29f, all)
                    all.shader = null
                    all.style = Paint.Style.STROKE
                    all.strokeWidth = 3f
                    all.color = 0x40101820
                    drawCircle(32f, 32f, 28f, all)
                    all.style = Paint.Style.FILL
                    all.color = 0xF2FFFFFF.toInt()
                    drawOval(16f, 13f, 30f, 24f, all)
                }
            }
        }

        /** Wisps of cloud that go on forever sideways. */
        val wisps: BitmapShader by lazy {
            fun at(x: Float, y: Float, cells: Int, seed: Int): Float {
                val (i, j) = floor(x).toInt() to floor(y).toInt()
                val node = { i: Int, j: Int -> chance(i.mod(cells) + j.mod(cells) * 57, seed) }
                val (u, v) = smooth(0f, 1f, x - i) to smooth(0f, 1f, y - j)
                return lerp(lerp(node(i, j), node(i + 1, j), u), lerp(node(i, j + 1), node(i + 1, j + 1), u), v)
            }
            val dots = IntArray(WISPS * WISPS) {
                val x = it % WISPS / WISPS.toFloat()
                val y = it / WISPS / WISPS.toFloat()
                var sum = 0f
                for ((k, cells) in listOf(3, 6, 12, 24).withIndex()) sum += at(x * cells, y * cells, cells, 231 + k) / (2 shl k)
                (smooth(.3f, .66f, sum) * 255).roundToInt() shl 24
            }
            BitmapShader(Bitmap.createBitmap(dots, WISPS, WISPS, Bitmap.Config.ARGB_8888), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR }
        }
    }
}
