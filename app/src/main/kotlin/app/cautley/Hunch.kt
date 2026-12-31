package app.cautley

import java.nio.ByteBuffer
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.ln1p
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Says how likely each app is to be opened next, or each thing to be done in one. It looks back in [VIEWS] ways. For each it has learnt what makes a moment back then like now:
 * the time, the day, what came before, the pause, how long it has rested. The more alike they are, the more it counts what was opened then. From that it makes up its mind.
 *
 * tools/hunch.py wrote down what it has learnt before it came here, from phones that other people have shared:
 * Shepard, Rahmati, Tossell, Zhong and Kortum, "LiveLab: measuring wireless networks and smartphone users in the field", ACM SIGMETRICS Performance Evaluation Review 38(3), 2010.
 * Aliannejadi, Zamani, Crestani and Croft, "Context-aware target apps selection and recommendation for enhancing personal mobile assistants", ACM TOIS 39(3), 2021 (LSApp, CC BY 4.0).
 * Yang et al., "FingerTip 20K: a benchmark for proactive and personalized mobile LLM agents", ICLR 2026 (CC BY 4.0).
 * Sapiezynski, Stopczynski, Lassen and Lehmann, "Interaction data from the Copenhagen Networks Study", Scientific Data 6, 2019 (MIT).
 */
class Hunch(private val all: FloatArray) {
    private var read = 0
    private val likeness = listOf(step(27, 24), step(24, VIEWS))
    private val little = read.also { read += VIEWS }
    private val plain = step(VIEWS + ABOUT, 1)
    private val mind = listOf(step(VIEWS + ABOUT + 5, 32), step(32, 32), step(32, 1))
    /** Where the numbers are about those who wait for an answer, if it knows about that. */
    private val wait = read.takeIf { it < all.size }

    constructor(from: ByteBuffer) : this(from.floats())

    private fun step(wide: Int, many: Int) = Step(read, wide, many).also { read += (wide + 1) * many }

    /** The [past] has the oldest first, and is over by [now]. Only what was opened from the home screen before can be next, and what has [asked] for it since some time. */
    fun chances(past: List<Moment>, now: Moment, asked: Map<String, Long> = emptyMap()): Map<String, Float> = Thought(past, now, asked, false).chances()

    /** How wrong it was, now that it is known what [came] after the [past], or null if nobody could have known. How each number should have been different goes into [slope]. */
    fun regret(past: List<Moment>, came: Moment, asked: Map<String, Long>, slope: FloatArray? = null): Float? {
        val thought = Thought(past, Moment("", came.at, ahead = came.ahead), asked, slope != null)
        val chance = thought.chances()[came.id] ?: return null
        if (slope != null) thought.back(came.id, slope)
        return -ln(chance.coerceAtLeast(1e-9f))
    }

    /** How wrong it is on average about the moments at these [places] in the [past]. */
    fun regret(past: List<Moment>, places: Iterable<Int>, asked: (Moment) -> Map<String, Long>) =
        places.mapNotNull { regret(past.subList(0, it), past[it], asked(past[it])) }.average()

    /**
     * What becomes of it after so many [steps] more, each over a few moments at some of these [places] in the [past]. This one stays as it is.
     * Something holds it back to what it was [first], so that what is learnt here only adds to that.
     */
    fun taught(first: Hunch, past: List<Moment>, places: List<Int>, steps: Int, random: Random, asked: (Moment) -> Map<String, Long>, goOn: () -> Unit): Hunch {
        val new = Hunch(all.copyOf())
        val speed = FloatArray(all.size)
        val spread = FloatArray(all.size)
        for (step in 1..steps) {
            goOn()
            val slope = FloatArray(all.size)
            val some = List(FEW) { places.random(random) }.count { new.regret(past.subList(0, it), past[it], asked(past[it]), slope) != null }
            if (some == 0) continue
            for (i in slope.indices) slope[i] = slope[i] / some + 4 * (new.all[i] - first.all[i])
            val steep = sqrt(slope.sumOf { it.toDouble() * it }).toFloat()
            for (i in slope.indices) {
                val it = slope[i] / max(1f, steep)
                speed[i] = .9f * speed[i] + .1f * it
                spread[i] = .999f * spread[i] + .001f * it * it
                new.all[i] -= PACE * speed[i] / (1 - .9f.pow(step)) / (sqrt(spread[i] / (1 - .999f.pow(step))) + 1e-8f)
            }
        }
        return new
    }

    fun numbers() = all.copyOf()

    /** All it goes by at one moment. To learn from that, it [keeps] every step on the way. */
    private inner class Thought(past: List<Moment>, now: Moment, asked: Map<String, Long>, private val keeps: Boolean) {
        private val n = past.size
        private val names = past.map(Moment::id).distinct()
        private val which = names.withIndex().associate { it.value to it.index }
        private val app = IntArray(n) { which.getValue(past[it].id) }
        private val tallies = List(names.size) { Tally() }
        private val whole = FloatArray(VIEWS)
        private val opened: List<Int>
        private val share = FloatArray(names.size)
        private val abouts = arrayOfNulls<FloatArray>(names.size)
        private val context: FloatArray
        private val scores = LinkedHashMap<String, Float>()
        private val waits = LinkedHashMap<String, FloatArray>()
        /** Of each moment looked at: where it is, what it is like, and what became of that. */
        private val seen = ArrayList<Triple<Int, FloatArray, FloatArray>>()
        private val likes = ArrayList<FloatArray>()

        init {
            // The last place is for now.
            fun at(i: Int) = if (i < n) past[i] else now
            fun recent(i: Int, k: Int) = if (i > k) app[i - 1 - k] else -1
            val gap = FloatArray(n + 1) { if (it == 0) minutes(1f) else minutes(days(past[it - 1].until, at(it).at)) }
            val spent = FloatArray(n + 1) { if (it == 0) minutes(0f) else minutes(days(past[it - 1].at, past[it - 1].until)) }
            val fresh = BooleanArray(n + 1) { it == 0 || at(it).at - past[it - 1].until > 3500 }
            var woke = 0
            val since = FloatArray(n + 1) {
                if (fresh[it]) woke = it
                minutes(days(at(woke).at, at(it).at))
            }
            val next = LongArray(n)
            val last = LongArray(names.size) { Long.MAX_VALUE }
            for (i in n - 1 downTo 0) {
                next[i] = last[app[i]]
                last[app[i]] = past[i].at
            }

            var x = FloatArray(27)
            for (j in n - 1 downTo max(0, n - LONG)) {
                val then = past[j]
                val mine = tallies[app[j]]
                val age = days(then.at, now.at)
                mine.last = min(mine.last, age)
                val apart = then.apart(now).toFloat()
                val soon = bell(apart / 20)
                val around = bell(apart / 60)
                val kind = one(then.weekend == now.weekend)
                val weekday = one(then.weekday == now.weekday)
                val before = one(recent(j, 0) == recent(n, 0))
                val earlier = one(recent(j, 1) == recent(n, 1))
                var shared = 0f
                var latest = 0f
                for (k in 0 until min(5, n)) {
                    val it = recent(n, k)
                    if (recent(j, 0) != it && recent(j, 1) != it && recent(j, 2) != it && recent(j, 3) != it && recent(j, 4) != it) continue
                    shared++
                    if (k < 3) latest++
                }
                val pause = bell((gap[n] - gap[j]) / .8f)
                // How long the app rested after that, next to how long it has rested by now.
                val rest = if (next[j] < now.at) days(then.at, next[j]) else -1f
                val rested = if (rest < 0) 0f else bell((ln(rest + MINUTE) - ln(mine.last + MINUTE)) / .7f)
                val longer = one(rest >= mine.last)
                if (keeps) x = FloatArray(27)
                x[0] = ln(age + MINUTE) / 3
                x[1] = exp(-age / .1f)
                x[2] = exp(-age)
                x[3] = exp(-age / 7)
                x[4] = age / 30
                x[5] = soon
                x[6] = around
                x[7] = bell(apart / 180)
                x[8] = kind
                x[9] = weekday
                x[10] = soon * kind
                x[11] = around * kind
                x[12] = soon * weekday
                x[13] = before
                x[14] = earlier
                x[15] = before * earlier
                x[16] = latest / 3
                x[17] = shared / 5
                x[18] = pause
                x[19] = before * pause
                x[20] = before * bell((spent[n] - spent[j]) / .8f)
                x[21] = one(fresh[j] == fresh[n])
                x[22] = bell(since[n] - since[j])
                x[23] = one(then.home)
                x[24] = rested
                x[25] = rested * around
                x[26] = longer
                val bent = likeness[0].run(x).bent()
                val like = likeness[1].run(bent)
                for (v in like.indices) like[v] = exp(like[v]).coerceIn(LEAST, MOST).also {
                    mine.like[v] += it
                    whole[v] += it
                }
                if (keeps) {
                    seen += Triple(app[j], x, bent)
                    likes += like
                }
                val month = half(age / 30)
                mine.rested += rested * month
                mine.longer += longer * month
                if (age < 30 * MINUTE) mine.now++
                if (!then.home) continue
                mine.opened++
                mine.often += half(age / 14)
                mine.home = min(mine.home, age)
            }

            opened = tallies.indices.filter { tallies[it].opened > 0 }
            val often = opened.sumOf { tallies[it].often.toDouble() }.toFloat()
            context = floatArrayOf(gap[n] / 4, spent[n] / 4, one(fresh[n]), since[n] / 4, ln(often + 1) / 5)
            for (i in opened) {
                val it = tallies[i]
                share[i] = (it.often + RARE) / (often + RARE * opened.size)
                val about = FloatArray(VIEWS + ABOUT)
                for (v in 0 until VIEWS) exp(all[little + v]).let { little -> about[v] = ln((it.like[v] + little * share[i]) / (whole[v] + little)) / 3 }
                floatArrayOf(
                    ln(share[i]) / 3, ln(it.last + MINUTE) / 3, ln(it.home + MINUTE) / 3, ln1p(it.opened) / 4, ln1p(it.now),
                    one(recent(n, 0) == i), one(recent(n, 1) == i), one(recent(n, 2) == i), ln((it.rested + .1f) / (it.longer + 1)) / 3,
                ).copyInto(about, VIEWS)
                abouts[i] = about
                scores[names[i]] = plain.run(about)[0] + mind.dropLast(1).fold(about + context) { it, step -> step.run(it).bent() }.let(mind.last()::run)[0]
            }
            if (wait != null) for ((id, at) in asked) {
                // Whoever has had an answer since waits no longer.
                val age = days(at, now.at)
                if (at > now.at || which[id]?.let { tallies[it].last <= age } == true) continue
                val waits = floatArrayOf(exp(-age * 24), exp(-age * 2), one(id !in scores)).also { waits[id] = it }
                scores[id] = (scores[id] ?: 0f) + waits.indices.sumOf { waits[it] * all[wait + it].toDouble() }.toFloat()
            }
        }

        fun chances(): Map<String, Float> {
            val most = scores.values.maxOrNull() ?: return emptyMap()
            val sum = scores.values.sumOf { exp(it - most).toDouble() }.toFloat()
            return scores.mapValues { exp(it.value - most) / sum }
        }

        /** The same way back, from what turned out to be [right] to every number that had a say in it. */
        fun back(right: String, slope: FloatArray) {
            val off = chances().mapValues { (id, it) -> it - one(id == right) }
            if (wait != null) for ((id, it) in waits) for (k in it.indices) slope[wait + k] += off.getValue(id) * it[k]
            val mine = Array(names.size) { FloatArray(VIEWS) }
            val others = FloatArray(VIEWS)
            for (i in opened) {
                val wrong = floatArrayOf(off.getValue(names[i]))
                val about = abouts[i]!!
                val steps = mind.dropLast(1).runningFold(about + context) { it, step -> step.run(it).bent() }
                val from = plain.back(about, wrong, slope)
                val more = mind.indices.reversed().fold(wrong) { it, k -> mind[k].back(steps[k], it, slope).also { if (k > 0) it.bent(steps[k]) } }
                for (v in 0 until VIEWS) {
                    val it = (from[v] + more[v]) / 3
                    val few = exp(all[little + v])
                    val own = tallies[i].like[v] + few * share[i]
                    mine[i][v] = it / own
                    others[v] -= it / (whole[v] + few)
                    slope[little + v] += it * few * (share[i] / own - 1 / (whole[v] + few))
                }
            }
            seen.forEachIndexed { j, (i, x, bent) ->
                // Past the bounds, a little more or less changes nothing.
                val it = FloatArray(VIEWS) { v -> likes[j][v].let { like -> if (like > LEAST && like < MOST) (mine[i][v] + others[v]) * like else 0f } }
                likeness[0].back(x, likeness[1].back(bent, it, slope).also { it.bent(bent) }, slope)
            }
        }
    }

    /** What there is to say about one app. Times are in days. */
    private class Tally {
        val like = FloatArray(VIEWS)
        var often = 0f
        var opened = 0f
        var now = 0f
        var last = 60f
        var home = 60f
        var rested = 0f
        var longer = 0f
    }

    /** Weighs [wide] numbers up in so [many] ways, by those that begin [at] some place. */
    private inner class Step(private val at: Int, private val wide: Int, private val many: Int) {
        private val base = at + wide * many

        fun run(of: FloatArray): FloatArray {
            val to = all.copyOfRange(base, base + many)
            for (i in 0 until wide) {
                val it = of[i]
                // Much of it often is nothing.
                if (it != 0f) for (o in 0 until many) to[o] += all[at + i * many + o] * it
            }
            return to
        }

        /** From how the outcome should have been different to how what went [in] should have, and how each weight should. */
        fun back(of: FloatArray, off: FloatArray, slope: FloatArray): FloatArray {
            for (o in 0 until many) slope[base + o] += off[o]
            return FloatArray(wide) { i ->
                var sum = 0f
                for (o in 0 until many) {
                    slope[at + i * many + o] += off[o] * of[i]
                    sum += off[o] * all[at + i * many + o]
                }
                sum
            }
        }
    }

    private companion object {
        const val VIEWS = 8
        /** How many numbers there are about an app itself. */
        const val ABOUT = 9
        /** The least and the most that one moment can count. */
        val LEAST = exp(-12f)
        val MOST = exp(12f)
        /** How many apps back it looks. */
        const val LONG = 1000
        const val RARE = .02f
        const val MINUTE = 1 / 1440f
        /** How many moments it learns from at a time, and how fast. */
        const val FEW = 32
        const val PACE = 3e-4f
        fun one(yes: Boolean) = if (yes) 1f else 0f
        fun days(from: Long, to: Long) = (to - from).coerceAtLeast(0) / 86_400_000f
        fun minutes(days: Float) = ln(days * 1440 + .1f)
        fun FloatArray.bent() = apply { for (i in indices) if (this[i] < 0) this[i] = 0f }
        /** Whatever was bent to nothing had no say. */
        fun FloatArray.bent(before: FloatArray) = apply { for (i in indices) if (before[i] <= 0) this[i] = 0f }
    }
}

fun ByteBuffer.floats() = FloatArray(remaining() / 4).also { asFloatBuffer().get(it) }
