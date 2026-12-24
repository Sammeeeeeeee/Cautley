package app.cautley

import android.graphics.Path
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** What the clock is to show. */
class Wish(
    val face: Face, val cut: Cut, val small: Cut, val said: List<String>,
    val seconds: Seconds = Seconds.None, val day: Day = Day.None, val date: String = "",
    /** Every number of seconds, for a clock in words. */
    val spelt: List<String> = emptyList(),
    /** How much of its way the sun has gone. */
    val through: Float = .5f,
)

/**
 * One thing the clock says. [at] is the middle of its foot, seen from the middle of the clock's foot.
 * What is on one [line] goes behind something together, and what has the same [slot] turns from one into the other.
 */
class Mark(
    val says: String, val at: Offset, val size: Float, val lower: Boolean, val slot: Int, val line: Int,
    val hue: Int = min(slot, 3), val turn: Float = 0f, val shape: Path? = null,
)

/** A clock at rest, seen from the middle of its foot. */
class Form(val places: List<Mark> = emptyList(), val rest: Rest = Rest())

/** Everything that goes with the figures, and where. */
class Rest(
    /** The figures, and how far up all of it goes. */
    val box: Rect = Rect.Zero, val top: Float = 0f,
    /** Where the words about what comes next stand: from the left of it, or [round] its [middle], or [piled] up. */
    val words: Rect = Rect.Zero, val middle: Float = 0f, val round: Float = 0f, val piled: Float = 0f,
    /** The line each strip is on, from side to side, and where the disc is this far through the minute. */
    val tape: Rect? = null, val week: Rect? = null, val disc: ((Float) -> Offset)? = null,
) {
    fun towards(to: Rest, t: Float) = Rest(
        lerp(box, to.box, t), lerp(top, to.top, t), lerp(words, to.words, t), lerp(middle, to.middle, t), lerp(round, to.round, t), lerp(piled, to.piled, t),
        between(tape, to.tape) { a, b -> lerp(a, b, t) }, between(week, to.week) { a, b -> lerp(a, b, t) },
        between(disc, to.disc) { a, b -> { lerp(a(it), b(it), t) } },
    )

    /** What is only there on one side stays where it is there. */
    private fun <T> between(from: T?, to: T?, lerp: (T, T) -> T) = if (from == null) to else if (to == null) from else lerp(from, to)
}

/** What stands in for the seconds until they are drawn. */
const val TENS = "tens"
const val ONES = "ones"
const val SPELT = "spelt"
const val DIAL = "dial"
const val SUN = "sun"
const val MOON = "moon"
/** The slot of the date when it is as big as the time. */
const val DATE = 6

/** The figures on their own, the biggest of them this [size], and the middle of the [gap] between their first two lines. */
private class Block(val marks: List<Mark>, val box: Rect, val size: Float, val gap: Float? = null)

/** Sets the clock no wider than [room] and no taller than [high]. [text] is how high the words about what comes next are. */
fun form(wish: Wish, room: Float, high: Float, dp: Float, text: Float = 12 * dp): Form {
    fun set(figures: Float) = wish.set(room, high, figures, dp, text)
    val form = set(high)
    if (wish.face == Face.Corner || form.rest.top >= -high) return form
    // The figures make way for what stands on them, and that gets smaller with them.
    var fits = 0f
    var most = -form.rest.box.top
    repeat(8) { ((fits + most) / 2).let { if (set(it).rest.top < -high) most = it else fits = it } }
    return set(fits)
}

/** The same, with [high] for the figures alone. */
private fun Wish.set(room: Float, whole: Float, high: Float, dp: Float, text: Float): Form {
    val corner = face == Face.Corner
    val left = corner || face == Face.Words || face == Face.Line
    val disc = DISC * dp
    val moving = seconds == Seconds.Level || seconds == Seconds.Travel
    // What moves up next to the figures has a lane of its own there. So has a number they are too thin for.
    val stop = seconds == Seconds.Punched && !face.round && figures(room, whole, high, 0f, dp).size * cut.solid(small) < PUNCH * dp
    val lane = if (!face.round && (seconds == Seconds.Level || stop)) 2 * disc + 8 * dp else 0f
    val orbit = if (!face.round) 0f else if (moving) 2 * disc + 6 * dp else if (seconds == Seconds.Full && face == Face.Sun) RAYS * dp else 0f
    val gap = if (day == Day.Between) BAND * dp else if (seconds == Seconds.Travel) 2 * disc + 4 * dp + .72f * text else 0f
    val block = figures(room - lane - 2 * orbit, whole, high, gap, dp)
    val to = Offset(-lane / 2, if (face.sinks) -lift(cut.cap * block.size, dp) else 0f)
    val marks = block.marks.map { it.moved(to) }.toMutableList()
    val box = block.box.translate(to)
    val parting = block.gap?.plus(to.y)
    val middle = box.center

    // Everything else goes on top of them, or for the one in the corner under them, one after another.
    var edge = if (!corner) box.top - orbit else if (lane > 0) box.bottom + disc - 8 * dp else box.bottom
    fun next(gap: Float, tall: Float) = if (corner) (edge + gap + tall).also { edge = it } else (edge - gap).also { edge = it - tall }
    fun strip(): Rect {
        val y = next(12 * dp, 2 * disc) - disc
        if (face.round) return min(room, LONG * dp).let { Rect(-it / 2, y, it / 2, y) }
        val wide = box.width.coerceIn(STRIP * dp, LONG * dp)
        val from = if (left || wide < box.width) box.left else max(-room / 2, middle.x - wide / 2)
        return Rect(from, y, from + wide, y)
    }

    // The perched seconds stand at the end of the line about what comes next, on the shoulder of something round or in the hollow of the moon.
    val perched = seconds == Seconds.Perched
    val size = if (corner) block.size * .42f else (block.size * .2f).coerceIn(44 * dp, 72 * dp)
    val lean = if (face == Face.Loose) .06f * cut.cap else 0f
    val pair = (2 * cut.wide + .05f + 4 * lean) * size
    fun perch(right: Float, foot: Float) = listOf(TENS, ONES).forEachIndexed { i, it ->
        marks += Mark(it, Offset(right - pair + (lean + cut.wide / 2 + i * (cut.wide + .05f + 2 * lean)) * size, foot), size, false, 4 + i, 7, 3, if (lean > 0) 14f * i - 7 else 0f)
    }
    if (perched && corner) perch(box.right + 10 * dp + pair, box.top + cut.cap * size)
    else if (perched && said[0] == MOON) perch(middle.x + box.width * .2f + pair / 2 + 4 * dp, box.bottom - box.height * .62f + cut.cap * size / 2)
    else if (perched && face.round) {
        // As far down as the round lets the corner of the first digit go.
        val right = min(box.right, room / 2)
        val clear = box.width / 2 + 8 * dp
        val out = (right - pair - middle.x).coerceAtLeast(0f)
        val stand = middle.y - sqrt((clear * clear - out * out).coerceAtLeast(0f))
        perch(right, stand)
        edge = min(edge, stand - cut.cap * size)
    }

    if (day == Day.Between) {
        val across = minOf(box.width, room, LONG * dp) - 8 * dp
        val letters = min(16.5f * dp, across / small[date].wide)
        val glyph = small.spread(date, across / letters)
        val tall = glyph.high * letters
        val y = parting?.plus(tall / 2) ?: next(14 * dp, tall)
        marks += Mark(date, Offset(if (left) box.left + 4 * dp + across / 2 else middle.x, y), letters, false, 7, 8, 0, shape = Path(glyph.path).apply { offset(-glyph.middle, 0f) })
    }

    // Nothing that moves gets close to the dock.
    val low = -30 * dp - disc - 4 * dp
    val reach = box.height / 2 + disc + 6 * dp
    val aside = box.right + 8 * dp + disc
    fun round(turn: Float) = middle + Offset(sin(turn), -cos(turn)) * reach
    fun up(part: Float): Offset {
        val y = min(lerp(min(box.bottom, -30 * dp), box.top, part), low)
        return Offset(if (face.round) middle.x + sqrt((reach * reach - (y - middle.y) * (y - middle.y)).coerceAtLeast(0f)) else aside, y)
    }
    val way: ((Float) -> Offset)? = when {
        stop -> Offset(aside, min(box.bottom - disc, low)).let { { _ -> it } }
        seconds == Seconds.Level -> ::up
        seconds != Seconds.Travel -> null
        // Round the dial goes a hand. Over the sun it rises and sets.
        face == Face.Dial -> ({ round(it * 2 * PI.toFloat()) })
        face == Face.Sun -> acos(((middle.y - low) / reach).coerceIn(-1f, 1f)).let { most -> { round(lerp(-most, most, it * 60 / 59)) } }
        else -> (parting?.takeIf { day != Day.Between } ?: (next(6 * dp, 2 * disc) - disc)).let { y -> { Offset(lerp(box.left + disc, box.right - disc, it * 60 / 59), y) } }
    }

    if (day == Day.Row) {
        val glyph = cut[date]
        val size = min(box.width / glyph.wide, if (left) block.size else 150 * dp)
        val foot = next(if (face == Face.Words) .12f * size else max(cut.type.below * block.size, 14 * dp), max(glyph.high, cut.cap) * size)
        marks += Mark(date, Offset(if (left) box.left + glyph.wide * size / 2 else middle.x, foot), size, false, DATE, 9, 0)
    }
    val tape = if (seconds == Seconds.Tape) strip() else null
    val week = if (day == Day.Week) strip() else null

    // Next to the small minutes there is room for the line about what comes next.
    val minutes = marks.filter { face == Face.Hour && it.line == 1 }.minByOrNull { it.at.x }?.let { Offset(it.at.x - cut.wide / 2 * it.size - 16 * dp, it.at.y) }?.takeIf { it.x - box.left > 12 * text }
    val row = if (perched && !corner && !face.round) next(14 * dp, max(text, (cut.cap + lean) * size)).also { perch(box.right, it) } else null
    val stands = minutes?.y ?: row ?: next(14 * dp, text)
    val end = if (row != null) box.right - pair - 12 * dp else if (lane > 0 && !corner) box.right else room / 2
    return Form(marks, Rest(
        // The disc climbs as high as the figures, and half of it over them.
        box, if (corner) box.top else if (seconds == Seconds.Level && !face.round) min(edge, box.top - disc) else edge, Rect(if (face.round) -room / 2 else box.left, stands, minutes?.x ?: end, stands),
        middle.x, if (face.round) 1f else 0f, if (minutes != null) 1f else 0f, tape, week, way,
    ))
}

private fun Mark.moved(by: Offset) = Mark(says, at + by, size, lower, slot, line, hue, turn, shape)

/** Those that stand behind the dock with their feet. */
private val Face.sinks get() = this == Face.Stacked || this == Face.Hour || this == Face.Loose
/** How far up a line this [tall] has to stand for the dock to hide no more than a fifth of it. */
private fun lift(tall: Float, dp: Float) = max(0f, 30 * dp - .2f * tall)

/** Sets only the figures, their first two lines at least [gap] apart if there is something to go between them. */
private fun Wish.figures(room: Float, whole: Float, high: Float, gap: Float, dp: Float): Block {
    val wide = cut.wide
    val cap = cut.cap
    val beside = cut.type.beside
    val below = cut.type.below
    val full = seconds == Seconds.Full
    val digits = if (full && face != Face.Words && !face.round) said + TENS + ONES else said
    val lines = (digits.size + 1) / 2
    // The lower clocks stand off the dock, to leave most of each figure in sight.
    val clear = (if (full) 30 else 20) * dp
    return when (face) {
        Face.Stacked -> {
            val size = minOf(room / (2 * wide + beside), high / (lines * cap + (lines - 1) * below), (high - gap) / (lines * cap + (lines - 2) * below + ROUND))
            val apart = max(below * size, if (gap > 0) gap + ROUND * size else 0f)
            val step = (cap + below) * size
            fun foot(line: Int) = if (line > 0) (line - lines + 1) * step else (2 - lines) * step - cap * size - apart
            val half = (wide + beside / 2) * size
            Block(digits.mapIndexed { i, it -> Mark(it, Offset((i % 2 - .5f) * (wide + beside) * size, foot(i / 2)), size, i > 1, i, i / 2) }, Rect(-half, foot(0) - cap * size, half, 0f), size, foot(0) + apart / 2)
        }
        Face.Line, Face.Corner -> {
            val pairs = digits.size / 2
            val spread = digits.size * wide + pairs * CLOSE + (pairs - 1) * APART
            // Up in the corner it leaves the top of the screen some air.
            val size = if (face == Face.Line) min(room / spread, (high - clear) / cap)
            else min(61 * dp / cap, if (seconds == Seconds.Perched) (room - 10 * dp) / (spread + .42f * (2 * wide + .05f)) else room / spread)
            val foot = if (face == Face.Line) -clear else 26 * dp - whole + cap * size
            val from = if (face == Face.Line) -spread / 2 * size else -room / 2
            Block(digits.mapIndexed { i, it -> Mark(it, Offset(from + (wide / 2 + i * (wide + CLOSE) + i / 2 * (APART - CLOSE)) * size, foot), size, face == Face.Line, i, 0) }, Rect(from, foot - cap * size, from + spread * size, foot), size)
        }
        Face.Hour -> {
            val size = minOf(room / (2 * wide + beside), (high - 16 * dp) / ((1.02f + SMALL) * cap), (high - gap) / ((1 + SMALL) * cap + ROUND))
            val apart = max(.02f * cap * size + 16 * dp, gap + ROUND * size)
            val step = (wide + beside) * size
            val small = size * SMALL
            val up = cap * size + apart
            val right = step / 2 + wide / 2 * size
            val last = digits.lastIndex
            Block(digits.mapIndexed { i, it ->
                if (i < 2) Mark(it, Offset((i - .5f) * step, 0f), size, true, i, 0)
                else Mark(it, Offset(right - (wide / 2 + (last - i) * (wide + beside) + (last / 2 - i / 2) * APART) * small, -up), small, false, i, 1)
            }, Rect(-right, -up - cap * small, right, 0f), size, apart / 2 - up)
        }
        Face.Words -> {
            val rise = cut[said[0]].high
            // Whatever goes in the gap needs it between the letters, not between their feet.
            val parted = gap > 0 && said.size > 1
            val more = if (parted) gap else 0f
            val steps = said.zipWithNext(cut::step).toMutableList()
            if (parted) steps[0] = cut[said[0]].low + cut[said[1]].high
            // The seconds are as big as the longest of them allows, so that they do not jump about. All of them has to be seen.
            val most = if (full) room / spelt.maxOf { cut[it].wide } else 0f
            val tall = if (full) spelt.maxOf { cut[it].high } + .22f else 0f
            val air = if (full) cut[said.last()].low + .04f else 0f
            val space = high - clear - more
            val all = steps.sum() + rise + air
            val size = minOf(room / said.maxOf { cut[it].wide }, 170 * dp, max(space / (all + tall), (space - most * tall) / all))
            val last = min(size, most)
            val under = if (full) clear + last * .22f else max(clear, lift(cut[said.last()].high * size, dp))
            val above = if (full) air * size + (tall - .22f) * last else 0f
            fun foot(line: Int): Float = if (line == said.lastIndex) -under - above else foot(line + 1) - steps[line] * size - if (line == 0) more else 0f
            val marks = said.mapIndexed { i, it -> Mark(it, Offset(cut[it].wide / 2 * size - room / 2, foot(i)), size, i > 0, i, i, min(i * 2, 3)) }
            Block(
                if (full) marks + Mark(SPELT, Offset(-room / 2, -under), last, true, 4, said.size) else marks,
                Rect(-room / 2, foot(0) - rise * size, room / 2, if (full) -under else foot(said.lastIndex)), size,
                if (parted) foot(0) + cut[said[0]].low * size + gap / 2 else null,
            )
        }
        Face.Loose -> {
            fun foot(i: Int) = Offset((i % 2 - .5f) * (wide + .1f * cap) + THROWN[i].x * wide, (THROWN[i].y - (lines - 2) * ROW) * cap)
            // Where the corners of each digit end up, for a size of 1.
            val corners = digits.indices.flatMap { i ->
                val turn = TURNED[i] * PI.toFloat() / 180
                listOf(-wide / 2, wide / 2).flatMap { x -> listOf(.53f * cap, -.47f * cap).map { y -> foot(i) + Offset(x * cos(turn) - y * sin(turn), x * sin(turn) + y * cos(turn) - .53f * cap) } }
            }
            val from = corners.minOf { it.x }
            val to = corners.maxOf { it.x }
            val top = corners.minOf { it.y }
            val size = min(room / (to - from), high / -top)
            Block(
                digits.mapIndexed { i, it -> Mark(it, (foot(i) - Offset((from + to) / 2, 0f)) * size, size, i > 1, i, i / 2, turn = TURNED[i]) },
                Rect(-(to - from) / 2 * size, top * size, (to - from) / 2 * size, 0f), size,
            )
        }
        Face.Dial -> {
            // What goes round it has to pass over the dock.
            val foot = if (seconds == Seconds.Travel) -(38 + 2 * DISC) * dp else 0f
            val size = min(room, high + foot)
            Block(listOf(Mark(said[0], Offset(0f, foot), size, true, 0, 0)), Rect(-size / 2, foot - size, size / 2, foot), size)
        }
        Face.Sun -> {
            val most = minOf(256 * dp, room, high)
            val moon = said[0] == MOON
            val size = if (moon) most * .62f else most
            // At the ends of its way it is half behind the dock.
            val up = sin(PI.toFloat() * through)
            val low = (if (moon) .16f - .17f * up else .725f - .55f * up) * most
            val x = (through - .5f) * min(106 * dp, room - most + 40 * dp)
            Block(listOf(Mark(said[0], Offset(x, low), size, true, 0, 0)), Rect(x - size / 2, low - size, x + size / 2, low), size)
        }
    }
}

/** Half as wide as the disc with the seconds. */
const val DISC = 17
/** What the date between the lines wants for itself, and the rays round the sun. */
private const val BAND = 40
const val RAYS = 24
/** How wide a strip is at least, or the disc of one day would cover the day before, and at most, or it would fall apart. */
private const val STRIP = 192
private const val LONG = 420
/** How high a number has to be to be read. */
private const val PUNCH = 15
private const val CLOSE = .035f
private const val APART = .1f
/** How far round digits go over the line, at the foot of one and the top of the next. */
private const val ROUND = .02f
/** How big the minutes are next to a big hour. */
private const val SMALL = .36f
/** Where each digit was thrown, seen from its place in a straight clock and in digits, how far it turned, and how far on the third line is. */
private val THROWN = listOf(Offset(-.015f, -1.1f), Offset(-.015f, -1.14f), Offset(.015f, 0f), Offset(.015f, -.04f), Offset(-.01f, 1.1f), Offset(-.01f, 1.06f))
private val TURNED = listOf(-7f, 6f, 5f, -9f, -6f, 7f)
private const val ROW = 1.1f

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
