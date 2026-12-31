package app.cautley

import android.app.usage.UsageEvents
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow

/** An app in use from the time [at] which it could be chosen [until] it was left. It was opened from the [home] screen or not, with the clock there and then [ahead] of UTC by so many minutes. */
class Moment(val id: String, val at: Long, val until: Long = at, val home: Boolean = true, val ahead: Int = TimeZone.getDefault().getOffset(at) / 60_000) {
    private val local = Math.floorDiv(at, 60_000L) + ahead
    val day = Math.floorDiv(local, 1440L)
    val minute = Math.floorMod(local, 1440L).toInt()
    val weekday = Math.floorMod(day + 3, 7L).toInt()
    val weekend = weekday >= 5

    /** How far apart two times of the day are, whatever the day. */
    fun apart(other: Moment) = abs(minute - other.minute).let { min(it, 1440 - it) }
}

/** Which app was in use when, for as long as that says something about what comes next. A look knows nothing of it. */
class Habits(private val context: Context) {
    private val file = File(context.filesDir, "habits")
    /** What stood in the dock whenever something was opened from here, so that it can be told how good that is. */
    private val shown = File(context.filesDir, "shown")
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val hunch get() = context.cautley.hunch.now
    /** What is written down, and what was opened from here since. The oldest first. */
    private var known = emptyList<Moment>()
    private var own = emptyList<Moment>()
    private var showed = ""
    /** Whether what is written down is from before 0.11, which took every change from app to app for an opening from here. */
    private var mixed = false
    /** Since when the home screen is there. */
    private var here = System.currentTimeMillis()
    /** By when whatever was open before is over. Android has the home screen back a little before it is told here, and looking only from then on would miss that. */
    val left get() = here - 1000
    var on = false
        private set

    /** Remembers. */
    suspend fun wake() {
        val now = System.currentTimeMillis()
        known = withContext(disk) {
            mixed = file.exists() && file.useLines { it.firstOrNull() } != HEAD
            all().filter { now - it.at in 0..LONG }.takeLast(MANY).also(::write)
                // The first time is slow, so it is not left to the moment when the home screen comes.
                .also { foresee(hunch, it, Moment("", now)) }
        }
        withContext(disk) { runCatching { shown.readLines().takeIf { it.size > MANY }?.let { shown.writeText(it.takeLast(MANY / 2).joinToString("") { "$it\n" }) } } }
        on = true
    }

    /** Everything that is written down. */
    fun all() = runCatching { file.readLines() }.getOrDefault(emptyList()).mapNotNull(::read)

    /** Of each opening from here: when the home screen came, what was opened, at which place of the dock and what follows it that was, or 0, and the dock. */
    fun shown() = runCatching { shown.readLines() }.getOrDefault(emptyList()).map { it.split('\t') }.filter { it.size == 4 }

    /** Nothing more is written down, and nothing is lost. */
    fun rest() {
        on = false
        known = emptyList()
        own = emptyList()
        showed = ""
    }

    /** The home screen is back, so what was opened from it is over. */
    fun arrive() {
        here = System.currentTimeMillis()
        own = own.map { if (it.until == OPEN) Moment(it.id, it.at, maxOf(it.at, left), true, it.ahead) else it }
    }

    /** The [id] was opened, while the [dock] was there and [next] would have come after it. */
    fun add(id: String, dock: List<String>, next: List<String>) {
        if (!on) return
        own = own + Moment(id, here, OPEN)
        showed += "$here\t$id\t${(dock + next).indexOf(id) + 1}\t${dock.joinToString(" ")}\n"
    }

    /** Writes down what is over. If Android has [seen] what there was since some time, that is worth more than what was opened from here. What is [mixed] is made again, as far as Android remembers, and then there is more to learn from it. */
    suspend fun learn(seen: (Long) -> List<Moment>?): Boolean = withContext(NonCancellable) {
        if (!on) return@withContext false
        val before = mixed
        val since = if (mixed) 0 else known.lastOrNull()?.until ?: 0
        val over = own.filter { it.until != OPEN }
        val stood = showed.also { showed = "" }
        val (old, new) = withContext(disk) {
            val all = seen(since)?.ifEmpty { null }?.map {
                // An app can have several icons, and only here it is known which it was.
                val mine = over.find { own -> own.id.substringBefore('/') == it.id.substringBefore('/') && abs(own.at - it.at) < 5000 }
                if (mine == null) it else Moment(mine.id, it.at, it.until, it.home, it.ahead)
            }
            runCatching { shown.appendText(stood) }
            if (mixed && all != null) {
                mixed = false
                val told = all.map(Moment::id).toSet()
                (known.filter { it.at < all.first().at || it.id !in told } + all).sortedBy(Moment::at).also(::write) to emptyList()
            } else known to (all ?: over).filter { it.at >= since }.also { runCatching { file.appendText(it.joinToString("", transform = ::line)) } }
        }
        if (!on) return@withContext false
        known = (old + new).takeLast(MANY)
        // Android can be a little late, and then the last one is still to come.
        own = own.filter { it !in over || it.until - 1000 > (known.lastOrNull()?.until ?: 0) }
        before && !mixed
    }

    suspend fun forget(ids: Set<String>) {
        own = own.filter { it.id !in ids }
        val kept = known.filter { it.id !in ids }
        if (kept.size == known.size) return
        known = kept
        withContext(NonCancellable + disk) {
            write(kept)
            shown.delete()
        }
    }

    private val past get() = known + own.filter { it.until != OPEN }

    /** The likeliest first, or nothing as long as too little is known. It takes longer than a frame may. */
    suspend fun suggest(dock: Set<String>): List<String> {
        val past = past
        val now = here
        if (past.size < FEW) return emptyList()
        val likely = withContext(Dispatchers.Default) { suggest(foresee(hunch, past, Moment("", now)), dock, now - past.last().at < 600_000) }
        // It can be turned off meanwhile.
        return if (on) likely else emptyList()
    }

    private fun line(it: Moment) = "${it.at}\t${it.until}\t${if (it.home) 1 else 0}\t${it.ahead}\t${it.id}\n"

    private fun read(line: String): Moment? {
        val (at, until, home, ahead, id) = line.split('\t').takeIf { it.size == 5 } ?: return null
        return Moment(id, at.toLongOrNull() ?: return null, until.toLongOrNull() ?: return null, home == "1", ahead.toIntOrNull() ?: return null)
    }

    private fun write(all: List<Moment>) {
        val new = File(file.path + ".new")
        runCatching {
            new.writeText(all.joinToString("", if (mixed) "" else "$HEAD\n", transform = ::line))
            new.renameTo(file)
        }
    }

    private companion object {
        /** Until when an app is in use that still is. */
        const val OPEN = Long.MAX_VALUE
        val LONG = TimeUnit.DAYS.toMillis(56)
        const val MANY = 6000
        const val HEAD = "2"
        const val FEW = 20
    }
}

/**
 * What Android has seen, one app after the other. What is none of these [ids], by their packages, only ends the one before.
 * Android can be late to say that the home screen is back. So whatever is still open was left by the time it [came].
 * What the phone came with often shows itself whenever somebody goes home or changes from app to app. So another home screen than [mine] only counts as one until that was there, or not at all if it was [before].
 */
fun UsageEvents.moments(homes: Set<String>, ids: Map<String, String>, mine: String, before: Boolean, came: Long = 0): List<Moment> = buildList {
    val event = UsageEvents.Event()
    var front = ""
    var since = 0L
    /** When the home screen came from which it was opened. */
    var home = 0L
    var met = before
    fun left(at: Long) = ids[front]?.let { add(Moment(it, if (home > 0) home else since, at, home > 0)) }
    while (getNextEvent(event)) {
        val next = when (event.eventType) {
            UsageEvents.Event.ACTIVITY_RESUMED -> event.packageName
            UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN -> ""
            else -> continue
        }
        val now = event.timeStamp
        if (next == front) continue
        // Some apps only pass on to another.
        if (front in homes || front == "" || now - since >= 1000) {
            left(now)
            home = if (front in homes && next !in homes && (front == mine || !met)) since else 0
        }
        if (next == mine) met = true
        front = next
        since = now
    }
    if (since < came) left(came)
}

/**
 * How likely each app is to be the next one opened from the home screen, after the [past].
 *
 * What is opened at one time of the day and seldom otherwise is a habit, and what the [hunch] makes of it depends on the rest. So it counts on top, until it has been followed:
 * three mornings in a row are enough for the fourth. A habit of workdays is none for the weekend, nor the other way round. How much that counts is not learnt, but chosen.
 */
fun foresee(hunch: Hunch, past: List<Moment>, now: Moment): Map<String, Float> {
    val due = past.habits(now, now.weekend)
    val other = past.habits(now, !now.weekend)
    val last = past.filter(Moment::home).associate { it.id to it.at }
    return hunch.chances(past, now).mapValues { (id, chance) ->
        val habit = due[id]
        when {
            habit == null -> chance * (1 - (other[id] ?: 0f)).pow(2)
            now.at - last.getValue(id) < 2 * AROUND * 60_000 -> chance
            else -> chance + .8f * habit * habit
        }
    }
}

/** What was opened around this time on three days of a kind or more: on how many of the last ones, and how seldom otherwise. All of that is 1. */
private fun List<Moment>.habits(now: Moment, weekend: Boolean): Map<String, Float> {
    val ever = HashMap<String, Float>()
    val here = HashMap<String, Float>()
    val due = HashMap<String, Float>()
    val times = HashMap<String, Int>()
    val seen = HashSet<Pair<String, Long>>()
    var day = Long.MIN_VALUE
    var days = 0
    var weight = 1f
    var sum = .5f
    for (it in asReversed()) {
        if (!it.home) continue
        val month = half((now.at - it.at) / 86_400_000f / 30)
        ever.merge(it.id, month, Float::plus)
        if (it.weekend != weekend) continue
        here.merge(it.id, month * bell(it.apart(now) / 45f), Float::plus)
        if (it.day >= now.day || it.apart(now) > AROUND) continue
        if (it.day != day) {
            day = it.day
            weight = half(days++ / 3f)
            sum += weight
        }
        if (!seen.add(it.id to day)) continue
        due.merge(it.id, weight, Float::plus)
        times.merge(it.id, 1, Int::plus)
    }
    return due.filterKeys { times.getValue(it) >= 3 }.mapValues { (id, it) -> it / sum * here.getValue(id) / ever.getValue(id) }
}

/** The likeliest first. What is in the [dock] only goes for something clearly likelier, in one [sitting] more so than after a break, or twice as likely. */
fun suggest(chances: Map<String, Float>, dock: Set<String>, sitting: Boolean) =
    chances.entries.sortedByDescending { (id, chance) -> if (id in dock) min(chance + if (sitting) .05f else .02f, 2 * chance + .003f) else chance }.map { it.key }

/** In minutes: how far from now still is around now. */
private const val AROUND = 40
fun half(lives: Float) = .5f.pow(lives)
fun bell(x: Float) = exp(-x * x / 2)
