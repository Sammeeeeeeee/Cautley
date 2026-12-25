package app.cautley

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow

/** An app opened [at] some time, with the clock there and then [ahead] of UTC by so many minutes. */
class Moment(val id: String, val at: Long, val ahead: Int = TimeZone.getDefault().getOffset(at) / 60_000) {
    private val local = Math.floorDiv(at, 60_000L) + ahead
    val day = Math.floorDiv(local, 1440L)
    val minute = Math.floorMod(local, 1440L).toInt()
    val weekday = Math.floorMod(day + 3, 7L).toInt()
    val weekend = weekday >= 5

    /** How far apart two times of the day are, whatever the day. */
    fun apart(other: Moment) = abs(minute - other.minute).let { min(it, 1440 - it) }
    fun days(since: Moment) = (at - since.at).coerceAtLeast(0) / 86_400_000f
}

/** What was opened from here and when, for as long as that says something. It never leaves the phone, and a look knows nothing of it. */
class Habits(context: Context) {
    private val file = File(context.filesDir, "habits")
    private val work = context.cautley.work
    private val disk = Dispatchers.IO.limitedParallelism(1)

    /** The oldest first, or null as long as nobody wants to know. */
    var past: List<Moment>? = null
        private set

    /** Remembers, and has [missed] say what else was opened since a time. */
    suspend fun wake(missed: (Long) -> List<Moment>) {
        val now = System.currentTimeMillis()
        past = withContext(disk) {
            val known = runCatching { file.readLines() }.getOrDefault(emptyList()).mapNotNull(::read)
            // Android takes a moment to say what we already know.
            val all = known + missed(known.lastOrNull()?.let { it.at + 60_000 } ?: 0)
            all.sortedBy(Moment::at).filter { now - it.at in 0..LONG }.takeLast(MANY).also(::write)
        }
    }

    /** Nothing more is written down, and nothing is lost. */
    fun rest() {
        past = null
    }

    fun add(id: String) {
        val moment = Moment(id, System.currentTimeMillis())
        past = (past ?: return).plus(moment).takeLast(MANY)
        work.launch(disk) { runCatching { file.appendText(line(moment)) } }
    }

    /** Forgets every app but these. */
    fun keep(ids: Set<String>) {
        val all = past ?: return
        val kept = all.filter { it.id in ids }
        if (kept.size == all.size) return
        past = kept
        work.launch(disk) { write(kept) }
    }

    private fun line(it: Moment) = "${it.at}\t${it.ahead}\t${it.id}\n"

    private fun read(line: String): Moment? {
        val (at, ahead, id) = line.split('\t').takeIf { it.size == 3 } ?: return null
        return Moment(id, at.toLongOrNull() ?: return null, ahead.toIntOrNull() ?: return null)
    }

    private fun write(all: List<Moment>) {
        val new = File(file.path + ".new")
        runCatching {
            new.writeText(all.joinToString("", transform = ::line))
            new.renameTo(file)
        }
    }

    private companion object {
        val LONG = TimeUnit.DAYS.toMillis(56)
        const val MANY = 2000
    }
}

/** What there is to say for one app, each a sum over its openings of which the older ones count for less. */
private class Tally {
    var often = 0f
    var ever = 0f
    var lately = 0f
    /** At this time of the day, on the same kind of day: a workday or the weekend. */
    var kind = 0f
    /** At this time of the day, on the same day of the week. */
    var weekday = 0f
    /** After the app that was opened last, as long after it as it is now. */
    var after = 0f
    var last: Moment? = null
    /** On how many of the last days like this it was opened around now, the latest counting most. */
    var due = 0f
    var seen = Long.MIN_VALUE
}

/**
 * How likely each app is to be the next one opened, after the [past], and how [often] each was opened before anybody kept count of when.
 *
 * Every clue is a guess of its own: the share an app had of the openings that were like now. They are weighed against each other as in a
 * regression (a conditional logit), with weights learnt from a year of 34 people's phones:
 * Shepard, Rahmati, Tossell, Zhong and Kortum, "LiveLab: measuring wireless networks and smartphone users in the field",
 * ACM SIGMETRICS Performance Evaluation Review 38(3), 2010.
 *
 * What is opened at one time of the day and seldom otherwise would never win against what is opened all day. So a habit counts on top of that,
 * until it has been followed. Its weight is not learnt, but chosen so that three mornings in a row are enough for the fourth.
 */
fun foresee(past: List<Moment>, now: Moment, often: Map<String, Float>): Map<String, Float> {
    val all = HashMap<String, Tally>()
    for (id in often.keys) all[id] = Tally()
    val sum = Tally()
    val latest = past.lastOrNull()
    fun gap(from: Moment, to: Moment) = ln(to.days(from) + MINUTE)
    past.forEachIndexed { i, it ->
        val age = now.days(it)
        val near = bell(it.apart(now) / 45f)
        val month = half(age / 30)
        val follows = if (i > 0 && past[i - 1].id == latest!!.id) month * bell(gap(past[i - 1], it) - gap(latest, now)) else 0f
        for (tally in arrayOf(all.getOrPut(it.id, ::Tally), sum)) {
            tally.often += half(age / 14)
            tally.ever += month
            tally.lately += half(age / 2)
            if (it.weekend == now.weekend) tally.kind += month * near
            if (it.weekday == now.weekday) tally.weekday += half(age / 60) * near
            tally.after += follows
            tally.last = it
        }
    }
    var days = 0
    var weight = 1f
    for (it in past.asReversed()) {
        if (it.weekend != now.weekend || it.day >= now.day || it.apart(now) > AROUND) continue
        if (it.day != sum.seen) {
            sum.seen = it.day
            weight = half(days++ / 3f)
            sum.due += weight
        }
        val tally = all.getValue(it.id)
        if (tally.seen == it.day) continue
        tally.seen = it.day
        tally.due += weight
    }

    // As long as the past is short, what is known from before it stands in for some of it.
    val before = GUESSED / often.values.sum().coerceAtLeast(1f)
    val scores = all.mapValues { (id, it) ->
        val share = (it.often + before * (often[id] ?: 0f) + RARE) / (sum.often + before * often.values.sum() + RARE * all.size)
        /** How much bigger its share was at times like this. With little to go by, it is taken to be the same. */
        fun lift(mine: Float, of: Float) = ln((mine + 4 * share) / (of + 4)) - ln(share)
        .755f * ln(share) + .52f * lift(it.lately, sum.lately) + .2f * lift(it.kind, sum.kind) + .19f * lift(it.weekday, sum.weekday) +
            .39f * lift(it.after, sum.after) - .1f * ln((it.last?.let(now::days) ?: 56f) + MINUTE)
    }
    val most = scores.values.maxOrNull() ?: return emptyMap()
    val whole = scores.values.sumOf { exp(it - most).toDouble() }.toFloat()
    return all.mapValues { (id, it) ->
        val followed = it.last?.let(now::days)?.let { it < 2 * AROUND * MINUTE } != false
        val habit = if (followed) 0f else it.due / (sum.due + .5f) * it.kind / it.ever
        exp(scores.getValue(id) - most) / whole + .8f * habit * habit
    }
}

/** The same, with the likeliest first. What is in the [dock] stays there unless something else is clearly likelier: in one sitting much more so than after a break. */
fun suggest(past: List<Moment>, now: Moment, often: Map<String, Float>, dock: Set<String>): List<String> {
    val stays = if (past.isNotEmpty() && now.days(past.last()) < 10 * MINUTE) 3.3f else 1.35f
    return foresee(past, now, often).entries.sortedByDescending { (id, it) -> if (id in dock) it * stays else it }.map { it.key }
}

/** In days. */
private const val MINUTE = 1 / 1440f
/** In minutes: how far from now still is around now. */
private const val AROUND = 40
/** For how many openings it counts what is only known by its number. */
private const val GUESSED = 20f
/** What an app that was never opened counts for. */
private const val RARE = .02f
private fun half(lives: Float) = .5f.pow(lives)
private fun bell(x: Float) = exp(-x * x / 2)
