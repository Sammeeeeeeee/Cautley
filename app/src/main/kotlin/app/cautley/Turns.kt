package app.cautley

import android.graphics.Path
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.MutatorMutex
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathSegment
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.TimeZone
import java.util.WeakHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Which hour it is here, counted since 1970. */
fun hour(now: Long) = Math.floorDiv(now + TimeZone.getDefault().getOffset(now), 3_600_000L).toInt()

/** What the four digits do when an hour begins. Then they are where they belong again, as they are when somebody touches the screen. */
class Turns {
    private var turn by mutableStateOf<Turn?>(null)
    private var touched by mutableStateOf(false)
    private val time = Animatable(0f)
    /** How much of it is left out. */
    private val calm = Animatable(0f)
    /** Whether the digits have to be gone first, or are at it. */
    val waits get() = turn != null && time.value == 0f
    val acts get() = turn != null && time.value > 0
    /** Counted each time somebody wants to see it now. */
    var asked by mutableIntStateOf(0)
    private val one = MutatorMutex()

    /** Whether there is one for this hour. It goes by how that is written, so there is none in other digits than ours. */
    fun knows(said: List<String>) = said.take(2).joinToString("") in TURNS

    /** Has the digits out of sight at once. */
    fun ready(said: List<String>) {
        turn = TURNS[said.take(2).joinToString("")]
        touched = false
    }

    /** Begins [after] so many milliseconds. Digits that are [there] already first go where they come from. */
    suspend fun play(said: List<String>, after: Long = 0, there: Boolean = false) = one.mutate {
        ready(said)
        val lasts = turn?.lasts ?: return@mutate
        try {
            time.snapTo(0f)
            calm.snapTo(if (there) 1f else 0f)
            delay(after)
            coroutineScope {
                val playing = launch {
                    if (there) calm.animateTo(0f, tween(420, easing = FastOutLinearInEasing))
                    time.animateTo(lasts, tween((lasts * 1000).toInt(), easing = LinearEasing))
                }
                val ending = launch {
                    snapshotFlow { touched }.first { it }
                    playing.cancel()
                    calm.animateTo(1f, spring(.8f, 260f))
                }
                playing.join()
                if (touched) ending.join() else ending.cancel()
            }
        } finally {
            turn = null
        }
    }

    /** Has them where they belong soon, or at once. */
    fun stop() {
        touched = true
    }
    fun drop() {
        turn = null
    }

    /** Where a point of one of the [places] goes, for a size of 1 seen from the middle of its foot. */
    private fun way(at: Mark, cut: Cut, stage: Stage, places: List<Mark?>, blind: Boolean): ((Speck) -> Unit)? {
        val turn = turn ?: return null
        if (at.slot > 3) return null
        val one = places[0] ?: return null
        val two = places[1] ?: return null
        val three = places[2] ?: return null
        val unit = TALL / cut.cap
        val size = at.size * stage.shrunk / unit
        val foot = stage.spot(at.at)
        val boards = Boards(
            depth(foot.y, at.size * stage.shrunk, stage.size.height) / size, (stage.size.height - foot.y) / size + TALL + .1f,
            cut.wide / 2 * unit, (two.at.x - one.at.x) / 2 / one.size * unit, foot.x / size, (stage.size.width - foot.x) / size,
            if (abs(three.at.y - one.at.y) < one.size * cut.cap / 2) 1f else 0f,
        )
        val now = time.value
        val move = turn.at(now, at.slot, boards)
        val calm = max(calm.value, smooth(turn.lasts - .2f, turn.lasts, now))
        return {
            val x = it.x
            val y = it.y
            it.x *= unit
            it.y *= unit
            it.blind = blind
            it.move()
            it.x = lerp(it.x / unit, x, calm)
            it.y = lerp(it.y / unit, y, calm)
        }
    }

    private val speck = Speck()
    private val shapes = List(4) { Path() }

    /** What a digit looks like at this moment, or null if it is as always. */
    fun shape(at: Mark, says: String, cut: Cut, stage: Stage, places: List<Mark?>): Path? {
        if (turn == null) return null
        val lines = cut[says].lines()
        val way = way(at, cut, stage, places, says == "0" && lines.none { it.inner }) ?: return null
        val into = shapes[at.slot]
        into.rewind()
        for (line in lines) {
            for (i in line.points.indices step 2) {
                speck.x = line.points[i]
                speck.y = line.points[i + 1]
                speck.inner = line.inner
                way(speck)
                if (i == 0) into.moveTo(speck.x, speck.y) else into.lineTo(speck.x, speck.y)
            }
            into.close()
        }
        return into
    }

    /** Where something [on] a digit is at this moment. */
    fun spot(on: Offset, at: Mark, cut: Cut, stage: Stage, places: List<Mark?>): Offset {
        val way = way(at, cut, stage, places, false) ?: return on
        speck.x = on.x
        speck.y = on.y
        speck.inner = false
        way(speck)
        return Offset(speck.x, speck.y)
    }
}

/** One line of an outline in short steps, x and y in turn. What is [inner] is a hole. */
private class Line(val points: FloatArray, val inner: Boolean)

private val lines = WeakHashMap<Glyph, List<Line>>()

/** The outline of a digit, from the middle of its foot, in steps short enough to bend. */
private fun Glyph.lines() = lines.getOrPut(this) {
    val all = mutableListOf<MutableList<Float>>()
    val at = FloatArray(8)
    /** Goes from the first point in [at] to the last, over those between. */
    fun go(ends: Int) {
        val from = at.copyOf()
        val long = (1..ends).sumOf { hypot(from[2 * it] - from[2 * it - 2], from[2 * it + 1] - from[2 * it - 1]).toDouble() }
        val steps = ceil(long / STEP).toInt()
        for (step in 1..steps) {
            val t = step.toFloat() / steps
            from.copyInto(at)
            for (left in ends downTo 1) for (i in 0 until 2 * left) at[i] = lerp(at[i], at[i + 2], t)
            all.last() += at[0] - middle
            all.last() += at[1]
        }
    }
    var first = Offset.Zero
    var last = Offset.Zero
    for (part in shape) {
        val points = part.points
        points.copyInto(at)
        when (part.type) {
            PathSegment.Type.Move -> {
                first = Offset(points[0], points[1])
                all += mutableListOf(first.x - middle, first.y)
            }
            PathSegment.Type.Line -> go(1)
            PathSegment.Type.Quadratic -> go(2)
            PathSegment.Type.Cubic -> go(3)
            PathSegment.Type.Close -> {
                floatArrayOf(last.x, last.y, first.x, first.y).copyInto(at)
                go(1)
            }
            else -> {}
        }
        if (points.size > 1) last = Offset(points[points.size - 2], points[points.size - 1])
    }
    fun area(line: List<Float>) = line.indices.step(2).sumOf { i ->
        val next = (i + 2) % line.size
        (line[i] * line[next + 1] - line[next] * line[i + 1]).toDouble()
    }
    val outer = all.map(::area).maxByOrNull(::abs) ?: 0.0
    all.map { Line(it.toFloatArray(), area(it) * outer < 0) }
}
private const val STEP = .015f

/**
 * Where a digit stands, for one that is [TALL]: how far it is out of sight the shortest way ([low]) and below the screen ([deep]), how wide half of one is,
 * how far each of the hour is from the middle between them ([gap]), and how far it is to both sides of the screen.
 * Whoever comes from the right has to pass the minutes if they are on the same line. Then those [wait], which is 1, or else 0.
 */
class Boards(val low: Float, val deep: Float, val half: Float, val gap: Float, val left: Float, val right: Float, val wait: Float)

/** A point of an outline on its way. Up is negative. */
class Speck {
    var x = 0f
    var y = 0f
    /** Whether it is on the inside of something round, and whether there is no such inside although it is round. */
    var inner = false
    var blind = false

    fun by(x: Float, y: Float) {
        this.x += x
        this.y += y
    }

    fun turn(by: Float, px: Float = 0f, py: Float = 0f) {
        val c = cos(by)
        val s = sin(by)
        val x = this.x - px
        val y = this.y - py
        this.x = px + x * c - y * s
        this.y = py + x * s + y * c
    }

    /** Pressed flat by this [much], and wider for it. */
    fun press(much: Float) {
        x *= 1 + much * .6f
        y *= 1 - much
    }

    fun size(by: Float, py: Float = 0f) {
        x *= by
        y = py + (y - py) * by
    }

    /** Its head goes aside, its foot stays. */
    fun bend(by: Float) {
        val high = -y / TALL
        x += by * high * high
        y += abs(by) * .35f * high * high
    }

    /** Turned about an upright line at [px], as somebody [far] away sees it who stands at [ex]. */
    fun swing(by: Float, px: Float = 0f, ex: Float = 0f, far: Float = 1.7f) {
        val out = x - px
        val near = far / (far + out * sin(by))
        x = ex + (px + out * cos(by) - ex) * near
        y = -TALL / 2 + (y + TALL / 2) * near
    }

    /** Turned head over heels. */
    fun tumble(by: Float) {
        val up = y + TALL / 2
        val near = 1.7f / (1.7f + up * sin(by))
        x *= near
        y = -TALL / 2 + up * cos(by) * near
    }

    /** Rolled over the ground like an egg, and as far along as that takes it. */
    fun roll(by: Float, half: Float) {
        turn(by, 0f, -TALL / 2)
        by(rolled(by, half), TALL / 2 - hypot(half * sin(by), TALL / 2 * cos(by)))
    }

    /** What is inside a round digit is an eye: it looks aside, opens wide, and has a [lid]. One that has no inside is shut as a whole. */
    fun eye(look: Float, lid: Float, wide: Float = 0f) {
        if (blind) y = -TALL / 2 + (y + TALL / 2) * (1 - smooth(.4f, 1f, lid) * .5f)
        if (!inner) return
        x = x * (1 + wide) + look
        y = max(-TALL / 2 + (y + TALL / 2) * (1 + wide * .35f), lerp(-.6f, -.045f, lid))
    }
}

/** How far an egg gets with so much of a turn. */
private fun rolled(by: Float, half: Float) = (half + TALL / 2) / 2 * by + (half - TALL / 2) / 4 * sin(2 * by)

/** How high a digit is for those who wrote the turns. */
private const val TALL = .65f
private const val TURN = PI.toFloat()

private fun part(x: Float) = x.coerceIn(0f, 1f)
/** From 0 to 1 the way a spring gets there: how [fast] it swings, and how soon it stops. */
private fun sprung(t: Float, fast: Float = 9.5f, stop: Float = .7f): Float {
    if (t <= 0) return 0f
    val way = fast * sqrt(1 - stop * stop)
    return 1 - exp(-stop * fast * t) * (cos(way * t) + stop * fast / way * sin(way * t))
}
/** There and back again on springs. */
private fun held(t: Float, from: Float, to: Float, fast: Float = 9f, stop: Float = .6f) = sprung(t - from, fast, stop) - sprung(t - to, fast, stop)
/** There and back again without. */
private fun pulse(t: Float, from: Float, to: Float, soft: Float = .16f) = smooth(from, from + soft, t) * (1 - smooth(to - soft, to, t))
/** A knock at 0 that rings out, and only how far it goes up. */
private fun ring(t: Float, fast: Float = 18f, stop: Float = 7f) = if (t <= 0) 0f else exp(-stop * t) * sin(fast * t)
private fun hop(t: Float, fast: Float = 12f, stop: Float = 5f) = max(ring(t, fast, stop), 0f)
/** Thrown up at 0 and back after so [long]: how much of its height it is at. */
private fun thrown(t: Float, long: Float) = if (t <= 0 || t >= long) 0f else 4 * (t / long) * (1 - t / long)
/** A door that opens, and falls shut at [slam]. */
private fun door(t: Float, open: Float, slam: Float) = sprung(t - open, 5f, .9f) * (1 - part((t - slam + .3f) / .3f).let { it * it })
/** How far from its place somebody still is who comes from where nobody saw them. */
private fun Boards.rise(t: Float, fast: Float = 9.5f, stop: Float = .7f) = (1 - sprung(t, fast, stop)) * low
private inline fun List<Float>.sum(of: (Float) -> Float) = fold(0f) { sum, it -> sum + of(it) }

/** What happens at an hour, and for how many seconds. For any moment it says how the digit in this slot moves: 0 and 1 are the hour, 2 and 3 the minutes. */
private class Turn(val lasts: Float, val at: (t: Float, i: Int, on: Boards) -> Speck.() -> Unit)

/** By how the hour is written, and after what they call it at bingo. */
private val TURNS = mapOf(
    // Midnight: four eyes, wide awake far too late.
    "00" to Turn(4.6f) { t, i, on ->
        val s = t - if (i < 2) 0f else .12f
        val nod = smooth(2.5f, 3.35f, s)
        val woke = smooth(3.5f, 3.56f, s)
        val blink = pulse(s, 1.5f, 1.72f, .09f) + pulse(s, 1.78f, 2f, .09f)
        val lid = lerp(max(lerp(.34f, 1f, nod) * (1 - woke), blink), 0f, woke)
        val look = (-smooth(.75f, .95f, s) + 2 * smooth(1.2f, 1.45f, s) - smooth(2.2f, 2.6f, s)) * .062f
        val wide = woke * (1 - smooth(3.9f, 4.5f, s)) * .2f
        val y = on.rise(t - i * .06f) - ring(s - 3.5f, 13f, 5f) * .07f;
        {
            eye(look, lid, wide)
            press(nod * (1 - woke) * .05f)
            by(0f, y)
        }
    },
    // Kelly's eye: the 1 whispers something. The 0 has heard, and winks.
    "01" to Turn(3.7f) { t, i, on ->
        val up = on.rise(t - i * .06f)
        when (i) {
            0 -> {
                val look = pulse(t, .8f, 2.15f, .2f)
                val wink = pulse(t, 2.4f, 3f, .13f)
                val tip = held(t, 2.32f, 3f, 11f);
                {
                    eye(look * .06f, max(look * .14f, wink))
                    press(wink * .05f)
                    turn(tip * .13f)
                    by(0f, up)
                }
            }
            1 -> {
                val near = held(t, 1.05f, 2.05f)
                val lean = -near * .1f + sin(26 * t) * .012f * pulse(t, 1.3f, 2f)
                val y = up - hop(t - 2.75f) * .12f;
                {
                    bend(lean)
                    by(near * .02f, y)
                }
            }
            else -> ({ by(0f, up) })
        }
    },
    // One little duck: she rolls her egg home.
    "02" to Turn(4.4f) { t, i, on ->
        val far = on.right + (if (i == 1) 2 * on.gap else 0f) + on.half + .1f
        fun left(fast: Float, stop: Float) = far * (1 - (sprung(t, fast, stop) + sprung(t - .8f, fast, stop) + sprung(t - 1.6f, fast, stop)) / 3)
        val egg = left(6.5f, .55f) / ((on.half + TALL / 2) / 2)
        when (i) {
            0 -> ({ roll(egg, on.half) })
            1 -> {
                // She stays behind it, however it lies.
                val own = left(4.6f, .95f)
                val x = max(own, rolled(egg, on.half) + hypot(on.half * cos(egg), TALL / 2 * sin(egg)) - on.half) + .03f * smooth(0f, .3f, own)
                val push = pulse(t, .02f, .4f) + pulse(t, .8f, 1.2f) + pulse(t, 1.6f, 2f)
                val sway = sin(11 * t) * .05f * smooth(0f, .4f, x)
                val sit = held(t, 2.95f, 3.25f, 14f) * .12f
                val wag = ring(t - 3.25f, 24f, 3.2f) * .1f * (1 - smooth(3.9f, 4.4f, t));
                {
                    bend(-push * .06f)
                    turn(sway)
                    press(sit)
                    turn(wag, 0f, -.05f)
                    by(x, 0f)
                }
            }
            else -> on.rise(t - (i - 2) * .06f - on.wait * 2.1f, 12f, .8f).let { up -> { by(0f, up) } }
        }
    },
    // Cup of tea: together they are the cup and its ear. Three sips.
    "03" to Turn(4.3f) { t, i, on ->
        val down = 3.05f
        if (i > 1) {
            val clink = ring(t - down - .12f, 26f, 9f) * .05f
            val up = on.rise(t - .1f - i * .05f);
            {
                press(clink)
                by(0f, up)
            }
        } else {
            val tip = sprung(t - .85f, 7f, .75f) * .15f + (sprung(t - 1.45f, 8f) + sprung(t - 2.05f, 8f)) * .08f - sprung(t - 2.75f, 10f, .8f) * .31f
            val gulp = listOf(1f, 1.5f, 2.1f).sum { ring(t - it, 20f) } * .03f + ring(t - down, 22f, 9f) * .09f
            val lift = held(t, .75f, 2.8f, 9f, .8f)
            val ahh = 1 + pulse(t, 3.35f, 4.1f, .3f) * .035f
            val corner = -on.gap - on.half * .7f - if (i == 1) on.gap else -on.gap
            val y = on.rise(t) - lift * .03f;
            {
                press(gulp)
                size(ahh)
                turn(-tip, corner)
                by(lift * .1f, y)
            }
        }
    },
    // Knock at the door: the 4 knocks until the 0 opens, has a look, and gets the door in its face.
    "04" to Turn(4.6f) { t, i, on ->
        val up = on.rise(t - i * .06f)
        val slam = 3.55f
        val knocks = listOf(1f, 1.26f, 1.52f)
        when (i) {
            0 -> {
                val open = door(t, 2f, slam) * 1.25f
                val shake = knocks.sum { ring(t - it, 34f, 12f) } * .05f + ring(t - slam, 30f, 9f) * .07f;
                {
                    swing(open, -on.half, on.gap)
                    bend(shake)
                    by(0f, up)
                }
            }
            1 -> {
                val rap = knocks.sum { pulse(t, it - .13f, it + .13f, .12f) }
                val peek = held(t, 2.45f, slam - .06f, 8f, .8f)
                val fright = hop(t - slam, 11f, 4.5f);
                {
                    bend(-peek * .2f)
                    turn(-rap * .08f + fright * .3f)
                    by(-rap * .03f - peek * .05f + fright * .12f, up - fright * .16f)
                }
            }
            else -> ring(t - slam, 26f, 8f).let { start -> { press(start * .05f); by(0f, up) } }
        }
    },
    // Man alive: a yawn goes round.
    "05" to Turn(4.7f) { t, i, on ->
        val from = listOf(.75f, 1.95f, 2.95f, 3.15f)[i]
        val much = listOf(1f, 1.15f, .6f, .6f)[i]
        val yawn = smooth(from, from + .75f, t) * (1 - smooth(from + 1.05f, from + 1.3f, t)) * much
        val quake = sin(44 * t) * .008f * smooth(.6f, 1f, yawn)
        val slump = (1 - smooth(from - .1f, from + .3f, t)) * .06f + ring(t - from - 1.25f, 13f, 5f) * .08f * much
        val side = if (i % 2 == 1) 1 else -1
        val up = on.rise(t - i * .06f, 6f, .85f);
        {
            val arm = if (i == 1) smooth(.4f, .62f, -y) * .09f else 0f
            eye(0f, 0f, yawn * .2f)
            press(slump)
            x = x * (1 - yawn * .07f) + quake
            y *= 1 + yawn * .15f
            y -= yawn * arm * part(x / on.half + .3f)
            bend(side * yawn * .05f)
            by(0f, up)
        }
    },
    // Half a dozen: two eggs roll into each other.
    "06" to Turn(3.5f) { t, i, on ->
        val hit = .85f
        if (i > 1) {
            val up = on.rise(t - (i - 2) * .06f - on.wait * 1.1f, 12f, .8f)
            val knock = ring(t - hit, 26f, 8f) * .05f;
            {
                press(knock)
                by(0f, up)
            }
        } else {
            val side = if (i == 1) 1 else -1
            val far = ((if (i == 1) on.right else on.left) + on.half + .15f) / ((on.half + TALL / 2) / 2)
            val away = far * max(1 - t / hit, 0f) + thrown(t - hit, .85f) * 1.1f + thrown(t - hit - .85f, .6f) * .5f + thrown(t - hit - 1.45f, .4f) * .18f
            val turned = side * (away + ring(t - 2.7f, 13f, 5f) * .05f);
            { roll(turned, on.half) }
        }
    },
    // Lucky seven: one reel after another stops, and the 7 takes its time.
    "07" to Turn(4.4f) { t, i, on ->
        val left = listOf(1.1f, 2.85f, 1.5f, 1.9f)[i] - t
        val turned = if (left <= 0) -ring(-left, 24f, 9f) * .4f else if (i == 1 && left < 1.6f) left * (4.2f + left * 5.5f) else left * 21
        val land = ring(t - 3.35f - i * .07f, 20f) * .07f
        val y = on.rise(t, 12f, .85f) - hop(t - 3.05f - i * .07f, 11f, 3.4f) * .2f;
        {
            tumble(turned)
            press(land)
            by(0f, y)
        }
    },
    // Garden gate: a pair of them, pushed open and swinging shut.
    "08" to Turn(3.6f) { t, i, on ->
        if (i > 1) on.rise(t - .35f - (i - 2) * .06f).let { up -> { by(0f, up) } }
        else {
            val side = if (i == 1) 1 else -1
            val open = -side * TURN / 2 * exp(-1.15f * t) * cos(5 * t) * (1 - smooth(2.6f, 3.5f, t))
            val up = on.rise(t, 15f, .95f);
            {
                swing(open, side * on.half, -side * on.gap)
                by(0f, up)
            }
        }
    },
    // Doctor's orders: say aah. Then the knee.
    "09" to Turn(4.6f) { t, i, on ->
        val up = on.rise(t - i * .06f)
        val hit = 3f
        when (i) {
            0 -> {
                val aah = held(t, 1.35f, 2.35f, 10f, .8f)
                val quake = sin(50 * t) * .006f * smooth(.7f, 1f, aah)
                val kick = held(t, hit, hit + .22f, 20f) * .4f
                val y = up - hop(t - hit - .03f, 12f, 6f) * .14f;
                {
                    eye(0f, 0f, aah * .26f)
                    this.y *= 1 + aah * .13f
                    x += quake
                    turn(kick, 0f, -.55f)
                    by(0f, y)
                }
            }
            1 -> {
                val look = held(t, 1f, 2.45f, 8f, .75f)
                val tap = held(t, hit - .1f, hit + .14f, 24f, .7f) * .3f - held(t, 2.6f, hit - .1f, 12f, .8f) * .16f
                val nod = ring(t - 3.6f, 16f, 3.5f) * .06f;
                {
                    eye(-look * .03f, 0f)
                    bend(-look * .11f)
                    turn(tap, 0f, -.45f)
                    press(nod)
                    by(look * .02f, up)
                }
            }
            else -> ring(t - hit - .06f, 26f, 8f).let { start -> { press(start * .04f); by(0f, up) } }
        }
    },
    // Downing Street: the door opens, and somebody comes out to be photographed.
    "10" to Turn(4.6f) { t, i, on ->
        val slam = 2.9f
        val out = 1.3f
        val up = on.rise(t - i * .06f)
        val start = ring(t - slam, 26f, 8f) * .05f
        when {
            i > 1 -> ({ press(start); by(0f, up) })
            i == 0 -> {
                val open = door(t, .8f, slam) * 1.3f;
                {
                    swing(open, -on.half, on.gap)
                    bend(start)
                    by(0f, up)
                }
            }
            t < out -> ({ by(0f, 2 * on.deep) })
            else -> {
                val step = part((t - out - .15f) / .95f)
                val pace = sin(step * 3 * TURN)
                val face = TURN / 2 * (1 - smooth(out, out + .4f, t)) + (held(t, 2.45f, 2.8f, 12f, .8f) - held(t, 2.85f, 3.3f, 12f, .8f)) * .75f
                val tall = ring(t - 3.6f, 11f, 4f) * .06f
                val x = -1.35f * on.gap * (1 - smooth(0f, 1f, step))
                val y = -abs(pace) * .05f - hop(t - slam, 14f, 7f) * .06f;
                {
                    swing(face)
                    press(tall)
                    turn(pace * .06f)
                    by(x, y)
                }
            }
        }
    },
    // Legs eleven: they walk in.
    "11" to Turn(2.5f) { t, i, on ->
        val every = .235f
        val stride = .46f
        val steps = 6
        val last = on.gap
        val s = t + .25f
        fun lands(step: Int) = if (step == steps) -last else last - (steps - 1 - step) * stride
        if (i > 1) {
            val up = on.rise(t - (i - 2) * .06f, 12f, .8f)
            val middle = if (i == 2) -last else last
            var give = 0f
            for (step in 0..steps) if (abs(lands(step) - middle) < .24f) give += ring(s - step * every, 20f, 9f) * .09f;
            {
                press(give)
                by(0f, up)
            }
        } else {
            // The right leg lands on even steps, the left one on odd ones and at the end.
            var from = lands(i) - 2 * stride
            var foot = from
            var air = 0f
            for (step in i..steps step 2) {
                val way = part((s - (step - 1) * every) / every)
                if (way <= 0) break
                foot = lerp(from, lands(step), smooth(0f, 1f, way))
                air = if (way < 1) sin(TURN * way) * (if (step == steps) .7f else 1f) else 0f
                if (way >= 1) from = lands(step)
            }
            val end = steps * every
            val stand = sprung(s - end + every * 1.2f, 11f, .62f)
            val hip = lerp(min(lands(0) - stride / 2 + stride * s / every, .12f), 0f, stand)
            val apart = lerp(.07f, last, stand) * if (i == 1) 1 else -1
            val lean = asin(((hip + apart - foot) / TALL).coerceIn(-.75f, .75f))
            val stamp = ring(s - end, 17f) * .1f
            val x = foot - if (i == 1) last else -last;
            {
                press(stamp)
                // The knee.
                this.x += .1f * air * sin(TURN * part(-y / TALL)) - y * tan(lean)
                y *= cos(lean)
                turn(air * .3f)
                by(x, -air * .085f)
            }
        }
    },
    // One dozen: the 1 strikes, the 2 is the bell.
    "12" to Turn(5f) { t, i, on ->
        val up = on.rise(t - i * .06f)
        val blows = listOf(1.15f, 2f, 2.85f)
        when (i) {
            0 -> {
                val lean = blows.sum { pulse(t, it - .06f, it + .3f, .06f) * .1f - smooth(it - .55f, it - .14f, t) * (1 - part((t - it + .14f) / .14f).let { way -> way * way }) * .3f };
                {
                    bend(lean * .35f)
                    turn(lean)
                    by(0f, up)
                }
            }
            1 -> {
                val rung = -blows.sum { ring(t - it, 8.5f, 1.5f) } * .2f * (1 - smooth(4.2f, 5f, t));
                {
                    turn(rung, 0f, -.62f)
                    by(0f, up)
                }
            }
            else -> blows.sum { ring(t - it, 40f, 5f) }.let { hum -> { by(hum * .018f, up) } }
        }
    },
    // Unlucky for some: the 3 comes off its nail.
    "13" to Turn(4.3f) { t, i, on ->
        val slip = .8f
        val drop = 1.95f
        val back = 2.5f
        val mend = 3.45f
        val up = on.rise(t - i * .06f)
        when {
            i == 0 -> {
                val stare = sprung(t - slip - .15f, 9f, .6f) * .09f + sprung(t - drop, 13f, .6f) * .11f
                val lean = stare * (1 - sprung(t - back - .16f, 18f, .5f)) + pulse(t, mend - .2f, mend + .2f, .19f) * .2f
                val y = up - hop(t - back - .16f, 12f, 6f) * .09f;
                {
                    bend(lean)
                    by(0f, y)
                }
            }
            i > 1 -> {
                val brushed = if (i == 3) ring(t - drop - .2f, 16f, 5f) * .09f + ring(t - back - .08f, 16f, 5f) * .07f else ring(t - drop - .25f, 14f, 6f) * .04f;
                {
                    turn(brushed)
                    by(0f, up)
                }
            }
            t < back -> {
                val s = max(t - slip, 0f)
                val fall = max(t - drop, 0f)
                val hangs = -.47f * (1 - exp(-2.5f * s) * cos(9.5f * s)) - fall * 1.4f
                val y = up + on.deep * 1.2f * (fall / (back - drop)).let { it * it };
                {
                    turn(hangs, on.half * .8f, -.6f)
                    by(-fall * .25f, y)
                }
            }
            else -> {
                val turned = lerp(2 * TURN, .13f, sprung(t - back, 9f, .72f)) * (1 - sprung(t - mend, 15f, .45f))
                val y = on.rise(t - back, 10.5f, .6f);
                {
                    turn(turned, 0f, -TALL / 2)
                    by(0f, y)
                }
            }
        }
    },
    // Valentine's Day: one heart, and then two.
    "14" to Turn(4.6f) { t, i, on ->
        fun beat(t: Float) = if (t <= 0) 0f else exp(-9 * t) * sin(min(11 * t, TURN)) * 2
        val thump = listOf(.95f, 1.75f, 2.4f, 2.95f, 3.45f).sum { beat(t - it) + beat(t - it - .19f) * .6f }
        val near = if (i < 2) held(t, 1.1f, 3.7f, 6f, .75f) else 0f
        val side = if (i % 2 == 1) 1 else -1
        val grown = 1 + thump * if (i < 2) .13f else .07f
        val y = on.rise(t - i * .06f) + (if (i < 2) -1 else 1) * thump * .02f;
        {
            size(grown, -TALL / 2)
            bend(-side * near * .07f)
            by(side * (thump * .035f - near * .012f), y)
        }
    },
    // Young and keen: they run in much too fast.
    "15" to Turn(3.4f) { t, i, on ->
        if (i > 1) {
            val up = on.rise(t - .1f - (i - 2) * .06f, 12f, .8f)
            val gust = ring(t - .6f - (i - 2) * .08f, 14f, 5f) * .1f;
            {
                bend(gust)
                by(0f, up)
            }
        } else {
            val first = i == 1
            val s = t - if (first) 0f else .2f
            val run = part(s / .62f)
            val home = part((t - if (first) 1.55f else 1.7f) / .62f)
            val short = (1 - run) * (1 - run)
            val past = (if (first) .2f else .1f) * (1 - on.wait * .7f) * (1 - short) + if (first) sprung(t - .8f, 16f, .6f) * .08f else -sprung(t - .84f, 14f, .6f) * .07f
            val x = -(on.left + on.half + if (first) 0f else .1f) * short + past * (1 - smooth(0f, 1f, home))
            val lean = .32f * (1 - run) * smooth(0f, .1f, run) - .34f * pulse(run, .55f, 1.6f, .3f) * (1 - smooth(.62f, .95f, s))
            val pace = sin(home * 3 * TURN)
            val y = -abs(sin(30 * s)) * .05f * (1 - run) - abs(pace) * .05f
            val attention = ring(t - if (first) 2.4f else 2.5f, 15f, 5f) * .09f + ring(t - .84f, 22f, 9f) * .06f;
            {
                press(attention)
                this.x -= this.y * lean
                turn(pace * .07f)
                by(x, y)
            }
        }
    },
    // Never been kissed: nearly. Then quickly.
    "16" to Turn(4.9f) { t, i, on ->
        val up = on.rise(t - i * .06f)
        val kiss = 3.1f
        val near = smooth(.9f, 1.75f, t) * (1 - sprung(t - 1.95f, 16f, .6f))
        val shy = held(t, 2f, 2.75f, 9f, .8f)
        when (i) {
            0 -> {
                val peck = pulse(t, kiss - .16f, kiss + .16f, .14f)
                val land = ring(t - 4.2f, 18f) * .1f
                val joy = smooth(3.55f, 4.15f, t) * 2 * TURN
                val y = up - thrown(t - 3.5f, .7f) * .17f;
                {
                    bend(near * .13f - shy * .08f + peck * .17f)
                    press(land)
                    swing(joy, far = 2.4f)
                    by(near * .02f + peck * .07f, y)
                }
            }
            1 -> {
                val stiff = sprung(t - kiss, 20f, .5f) - sprung(t - 3.5f, 8f, .8f)
                val melt = pulse(t, 3.4f, 4.5f, .35f)
                val lean = -near * .1f + shy * .06f + sin(8 * (t - 3.4f)) * .06f * melt;
                {
                    y *= 1 + stiff * .07f
                    press(melt * .09f)
                    bend(lean)
                    swing(shy * .7f)
                    by((shy - near) * .02f, up)
                }
            }
            else -> (hop(t - kiss - .05f - (i - 2) * .06f) * .06f).let { start -> { by(0f, up - start) } }
        }
    },
    // Dancing queen.
    "17" to Turn(4.7f) { t, i, on ->
        val beat = .5f
        val go = .55f
        val s = (t - go) / beat
        val late = i * .26f
        val spin = smooth(4 + late, 5.5f + late, s) * 2 * TURN
        val dance = smooth(0f, .4f, s) * (1 - smooth(4f, 4.4f, s)) + smooth(6f, 6.4f, s) * (1 - smooth(7.2f, 8f, s))
        val sway = sin(TURN * s) * dance * if (s > 5 && i % 2 == 1) -1 else 1
        val sink = abs(sin(TURN * s)) * dance * .07f + hop(t - go - (5.5f + late) * beat, 17f, 8f) * .1f
        val y = on.rise(t - i * .07f) - sin(TURN * part((s - 4 - late) / 1.5f)) * .16f;
        {
            press(sink)
            val high = part(-this.y / TALL)
            x += sway * (.13f * sin(TURN * high) - .1f * high)
            swing(spin, far = 2.4f)
            by(0f, y)
        }
    },
    // Coming of age: the 8 grows up while the 1 watches.
    "18" to Turn(4.4f) { t, i, on ->
        val up = on.rise(t - i * .06f)
        val spurts = listOf(1.1f, 1.75f, 2.4f)
        val size = .36f + .2f * sprung(t - 1.1f, 15f, .4f) + .22f * sprung(t - 1.75f, 15f, .4f) + .36f * sprung(t - 2.4f, 15f, .4f) - .14f * sprung(t - 3.25f, 11f, .75f)
        when (i) {
            0 -> {
                val lean = max((1 - size) * sprung(t - .7f, 8f, .8f), 0f) * .28f
                val toes = 1 + held(t, 2.6f, 3.3f, 9f, .8f) * .1f
                val y = up - spurts.sum { hop(t - it, 13f, 7f) } * .06f;
                {
                    this.y *= toes
                    bend(lean)
                    by(0f, y)
                }
            }
            1 -> {
                val strain = spurts.sum { pulse(t, it - .22f, it + .02f, .1f) } * .16f
                val stretch = spurts.sum { ring(t - it, 15f, 6f) } * .12f;
                {
                    press(strain)
                    size(size)
                    y *= 1 + stretch
                    x *= 1 - stretch * .6f
                    by(0f, up)
                }
            }
            else -> ring(t - 2.45f, 20f, 8f).let { give -> { press(give * .06f); by(0f, up) } }
        }
    },
    // Goodbye teens: the 9 leaves for good, and has forgotten something.
    "19" to Turn(5f) { t, i, on ->
        val up = on.rise(t - i * .06f)
        val land = 4.1f
        when (i) {
            0 -> {
                val lean = sin(12 * (t - 1.5f)) * .15f * pulse(t, 1.5f, 3.2f, .3f) + .05f * pulse(t, 1.5f, 3.4f, .3f)
                val y = up - hop(t - land, 13f, 6f) * .08f;
                {
                    bend(lean)
                    by(0f, y)
                }
            }
            1 -> {
                val go = part((t - 1.05f) / 1.35f)
                val come = part((t - 3.35f) / (land - 3.35f))
                val away = go * (1 - come)
                val steps = (if (go < 1) abs(sin(go * 5 * TURN)) else 0f) + abs(sin(come * 3 * TURN)) * 1.4f
                val about = held(t, .8f, 2.4f, 9f, .9f) * TURN
                val wave = sin(15 * (t - 2.65f)) * pulse(t, 2.65f, 3.35f, .12f) * .3f
                val thud = ring(t - land, 18f, 6f) * .13f
                val y = up - away * .16f - steps * .07f * (1 - .6f * away);
                {
                    press(thud)
                    swing(about, far = 2.4f)
                    turn(wave)
                    size(1 - .68f * away)
                    by(-.12f * away, y)
                }
            }
            else -> ring(t - land, 20f, 8f).let { give -> { press(give * .06f); by(0f, up) } }
        }
    },
    // One score: kick-off.
    "20" to Turn(4.4f) { t, i, on ->
        val up = on.rise(t - i * .06f)
        val kick = 1.35f
        val long = 1.25f
        val down = kick + long
        val thud = ring(t - down, 20f, 8f) + ring(t - down - .55f, 20f, 8f) * .4f
        when (i) {
            0 -> {
                val back = smooth(.85f, 1.22f, t) * (1 - smooth(1.25f, 1.36f, t))
                val swung = back * .42f - held(t, 1.27f, 1.7f, 17f, .75f) * .5f
                val watch = pulse(t, 1.6f, 2.7f, .3f) * .1f
                val y = up - listOf(2.75f, 3.15f, 3.5f).sum { thrown(t - it, .34f) } * .13f;
                {
                    bend(watch)
                    turn(swung, 0f, -.5f)
                    by(-back * .04f, y)
                }
            }
            1 -> {
                // Off the edge of the screen and back.
                val way = part((t - kick) / long)
                val x = (1 - abs(2 * way - 1)) * max(on.right - on.half, 0f)
                val y = up - thrown(t - kick, long) * 1.3f - thrown(t - down, .55f) * .2f - thrown(t - down - .55f, .32f) * .06f
                val dent = thud * .16f + ring(t - kick + .02f, 24f, 10f) * .12f
                val spin = 4 * TURN * way;
                {
                    press(dent)
                    turn(spin, 0f, -TALL / 2)
                    by(x, y)
                }
            }
            else -> ({ press(thud * .06f); by(0f, up) })
        }
    },
    // Key of the door: that is the 1.
    "21" to Turn(4.9f) { t, i, on ->
        val up = on.rise(t - i * .06f)
        val twist = 1.85f
        val slam = 3.45f
        when (i) {
            0 -> {
                val open = door(t, 2.4f, slam) * 1.2f
                val click = ring(t - 1.55f, 30f, 11f) * .03f + ring(t - twist - .3f, 34f, 10f) * .05f + ring(t - slam, 30f, 9f) * .07f;
                {
                    swing(open, -on.half, on.gap)
                    bend(click)
                    by(0f, up)
                }
            }
            1 -> {
                val lies = held(t, .8f, 3.6f, 9f, .75f)
                val twisted = TURN * (smooth(twist, twist + .3f, t) - smooth(2.75f, 3.05f, t))
                val x = lies * (TALL / 2 - on.half + .08f - on.wait * .06f) - held(t, 1.42f, 2.3f, 14f, .8f) * .11f;
                {
                    swing(twisted, far = 9f)
                    turn(-TURN / 2 * lies, 0f, -TALL / 2)
                    by(x, up)
                }
            }
            else -> ring(t - slam, 26f, 8f).let { start -> { press(start * .05f); by(0f, up) } }
        }
    },
    // Two little ducks: they swim in, and one goes under for a bite.
    "22" to Turn(4.6f) { t, i, on ->
        if (i > 1) {
            val wave = exp(-.75f * t) * (1 - smooth(3.4f, 4.4f, t))
            val turned = sin(4.6f * t - i * .9f) * .045f * wave
            val y = on.rise(t - (i - 2) * .06f - on.wait * 1.2f, 12f, .8f) + sin(4.6f * t - i * .9f + 1) * .022f * wave;
            {
                turn(turned)
                by(0f, y)
            }
        } else {
            val s = t - i * .2f
            val calm = 1 - smooth(3.5f, 4.5f, t)
            val dives = i == 0
            val under = if (dives) sprung(t - 2.05f, 12f, .72f) - sprung(t - 3.05f, 10f, .6f) else 0f
            val paddle = if (dives) sin(26 * t) * .09f * pulse(t, 2.3f, 3.05f) else 0f
            val lean = if (dives) ring(t - 3.3f, 34f, 4.5f) * .07f else -sprung(t - 2.2f, 9f, .6f) * .13f * (1 - sprung(t - 3.2f, 9f, .6f))
            val back = if (dives) 0f else (sprung(t - 2, 8f, .9f) - sprung(t - 3.3f, 6f, .9f)) * .09f
            val tilt = cos(5.2f * s + i) * .05f * calm - under * 1.95f + paddle
            val x = (1 - sprung(s, 2.9f, .96f)) * max(on.right + on.half + .15f, 1.2f) + under * .06f + back
            val y = sin(5.2f * s + i) * .02f * calm + under * .02f;
            {
                bend(lean)
                turn(tilt, .02f, -.09f)
                by(x, y)
                // What is under water is out of sight.
                if (under > .02f) this.y = min(this.y, .0075f)
            }
        }
    },
    // The Lord is my shepherd: counting sheep.
    "23" to Turn(5f) { t, i, on ->
        val late = (if (on.wait > 0) 3 - i else listOf(1, 0, 3, 2)[i]) * .42f
        val leaps = 3
        val long = .46f
        val s = (t - late) / long
        val leap = floor(s).coerceIn(0f, leaps.toFloat())
        val way = if (s <= 0 || leap == leaps.toFloat()) 0f else s - leap
        val x = -(on.left + on.half + .1f) * (1 - (leap + way) / leaps)
        val y = -thrown(way, 1f) * if (i < 2) .2f else .14f
        val nose = if (s <= 0 || leap == leaps.toFloat()) 0f else -cos(TURN * way) * .26f
        val sleep = smooth(3.3f, 3.9f, t) * (1 - smooth(4.4f, 4.95f, t))
        val land = (1..leaps).fold(0f) { sum, it -> sum + ring(t - late - it * long, 20f, 9f) } * .12f + sleep * .05f;
        {
            press(land)
            bend(sleep * if (i % 2 == 1) .05f else -.05f)
            turn(nose, 0f, -TALL / 2)
            by(x, y)
        }
    },
)
