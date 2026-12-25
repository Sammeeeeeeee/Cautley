package app.cautley

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.ln1p
import kotlin.math.max
import kotlin.math.min

/**
 * Says how likely each app is to be opened next. It looks back in [VIEWS] ways. For each it has learnt what makes a moment back then like now: the time, the day,
 * the apps before, the pause, how long the app has rested. The more alike they are, the more it counts what was opened then. From that it makes up its mind.
 *
 * tools/hunch.py wrote down what it has learnt, from a year of 34 people's phones:
 * Shepard, Rahmati, Tossell, Zhong and Kortum, "LiveLab: measuring wireless networks and smartphone users in the field",
 * ACM SIGMETRICS Performance Evaluation Review 38(3), 2010.
 */
class Hunch(from: ByteBuffer) {
    private val likeness = listOf(Step(from, 27, 24), Step(from, 24, VIEWS))
    private val little = from.floats(VIEWS)
    private val plain = Step(from, VIEWS + ABOUT, 1)
    private val mind = listOf(Step(from, VIEWS + ABOUT + 5, 32), Step(from, 32, 32), Step(from, 32, 1))

    /** The [past] has the oldest first, and is over by [now]. Only what was opened from the home screen before can be next. */
    fun chances(past: List<Moment>, now: Moment): Map<String, Float> {
        val n = past.size
        if (n == 0) return emptyMap()
        val names = past.map(Moment::id).distinct()
        val which = names.withIndex().associate { it.value to it.index }
        val app = IntArray(n) { which.getValue(past[it].id) }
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

        val all = List(names.size) { Tally() }
        val whole = FloatArray(VIEWS)
        val x = FloatArray(27)
        for (j in n - 1 downTo max(0, n - LONG)) {
            val then = past[j]
            val mine = all[app[j]]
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
            val like = likeness[1].run(likeness[0].run(x).bent())
            for (v in like.indices) exp(like[v].coerceIn(-12f, 12f)).let {
                mine.like[v] += it
                whole[v] += it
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

        val opened = all.indices.filter { all[it].opened > 0 }
        val often = opened.sumOf { all[it].often.toDouble() }.toFloat()
        val scores = opened.associate { i ->
            val it = all[i]
            val share = (it.often + RARE) / (often + RARE * opened.size)
            val about = FloatArray(VIEWS + ABOUT)
            for (v in 0 until VIEWS) about[v] = ln((it.like[v] + little[v] * share) / (whole[v] + little[v])) / 3
            floatArrayOf(
                ln(share) / 3, ln(it.last + MINUTE) / 3, ln(it.home + MINUTE) / 3, ln1p(it.opened) / 4, ln1p(it.now),
                one(recent(n, 0) == i), one(recent(n, 1) == i), one(recent(n, 2) == i), ln((it.rested + .1f) / (it.longer + 1)) / 3,
            ).copyInto(about, VIEWS)
            val context = floatArrayOf(gap[n] / 4, spent[n] / 4, one(fresh[n]), since[n] / 4, ln(often + 1) / 5)
            names[i] to plain.run(about)[0] + mind.dropLast(1).fold(about + context) { it, step -> step.run(it).bent() }.let(mind.last()::run)[0]
        }
        val most = scores.values.maxOrNull() ?: return emptyMap()
        val sum = scores.values.sumOf { exp(it - most).toDouble() }.toFloat()
        return scores.mapValues { exp(it.value - most) / sum }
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

    /** Weighs [wide] numbers up in so [many] ways. */
    private class Step(from: ByteBuffer, private val wide: Int, private val many: Int) {
        private val weights = from.floats(wide * many)
        private val base = from.floats(many)

        fun run(of: FloatArray): FloatArray {
            val to = base.copyOf()
            for (i in 0 until wide) {
                val it = of[i]
                // Much of it often is nothing.
                if (it != 0f) for (o in 0 until many) to[o] += weights[i * many + o] * it
            }
            return to
        }
    }

    private companion object {
        const val VIEWS = 8
        /** How many numbers there are about an app itself. */
        const val ABOUT = 9
        /** How many apps back it looks. */
        const val LONG = 1000
        const val RARE = .02f
        const val MINUTE = 1 / 1440f
        fun one(yes: Boolean) = if (yes) 1f else 0f
        fun days(from: Long, to: Long) = (to - from).coerceAtLeast(0) / 86_400_000f
        fun minutes(days: Float) = ln(days * 1440 + .1f)
        fun FloatArray.bent() = apply { for (i in indices) if (this[i] < 0) this[i] = 0f }
    }
}
