package app.cautley

import android.Manifest
import android.app.AlarmManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Something to be at or to do: when, if it has an hour, and up to when it matters. */
class Next(val title: String, val at: Long?, val by: Long, val open: Intent, val task: Boolean = false, val link: Uri? = null)

fun Context.may(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/** How long something is still next after it has begun. */
private val GRACE = TimeUnit.MINUTES.toMillis(15)

/** How long what the calendar said is good for, as long as it does not say that something has changed. */
private val AGAIN = TimeUnit.MINUTES.toMillis(15)

/** For the search, everything counts that is in the calendar for the year to come. */
const val YEAR = 365L
fun Context.planned(now: Long) = if (may(Manifest.permission.READ_CALENDAR)) events(now, YEAR) else emptyList()

/** What is in the calendar, up to so many days [ahead] of the time when it is next asked. What takes a whole day has no hour, and only counts if there is more than one. */
private fun Context.events(now: Long, ahead: Long = 1): List<Next> = runCatching {
    val from = now - GRACE
    val span = CalendarContract.Instances.CONTENT_URI.buildUpon()
        .also { ContentUris.appendId(it, from) }
        .also { ContentUris.appendId(it, now + AGAIN + TimeUnit.DAYS.toMillis(ahead)) }
        .build()
    contentResolver.query(
        span,
        arrayOf(
            CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
            CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.DESCRIPTION, CalendarContract.Instances.ALL_DAY,
        ),
        (if (ahead > 1) "" else "${CalendarContract.Instances.ALL_DAY}=0 AND ") + "${CalendarContract.Instances.VISIBLE}=1 AND " +
            "${CalendarContract.Instances.BEGIN}>=$from AND ${CalendarContract.Instances.SELF_ATTENDEE_STATUS}!=" +
            CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED,
        null, CalendarContract.Instances.BEGIN,
    )?.use { row ->
        buildList {
            while (row.moveToNext()) {
                val title = row.getString(1)?.trim().orEmpty()
                val begin = row.getLong(2)
                // That is written down as it is in Greenwich.
                val day = if (row.getInt(6) == 1) Instant.ofEpochMilli(begin).atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() else null
                if (title.isNotEmpty()) add(Next(title, begin.takeIf { day == null }, day ?: begin, Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, row.getLong(0)))
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, row.getLong(3)),
                    link = listOf(4, 5).firstNotNullOfOrNull { row.getString(it)?.let(CALLS::find) }?.value?.toUri()))
            }
        }
    }
}.getOrNull().orEmpty()

/** The next two of them, up to a day ahead. The same thing often sits in two places. */
private fun List<Next>.next(now: Long) = filter { it.by - now in -GRACE..TimeUnit.DAYS.toMillis(1) }.sortedBy(Next::by).distinctBy { it.title to it.at }.take(2)

/** What is in the calendar. It is asked when it says that something has changed, and now and then. */
@Composable
private fun rememberEvents(visit: Visit, choices: Choices): List<Next> {
    val context = LocalContext.current
    // Android only allows it in a window of its own, or in another app.
    val may = remember(visit.arrivals, visit.covered) { context.may(Manifest.permission.READ_CALENDAR) } && choices.events
    var changes by remember { mutableIntStateOf(0) }
    DisposableEffect(may) {
        val eye = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(self: Boolean) { changes++ }
        }
        if (may) runCatching { context.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, eye) }
        onDispose { context.contentResolver.unregisterContentObserver(eye) }
    }
    val events by produceState(emptyList<Next>(), may, changes, visit.now / AGAIN) {
        value = if (may) withContext(Dispatchers.IO) { context.events(visit.now) } else emptyList()
    }
    return events
}

/** What is on the lists of other apps. Not all of them say when that has changed, but it takes another app or the notification panel to change it. */
@Composable
private fun rememberTasks(visit: Visit, choices: Choices): List<Next> {
    val context = LocalContext.current
    val asked = remember { intArrayOf(-1) }
    val tasks by produceState(emptyList<Next>(), visit.arrivals, visit.covered, choices.tasks) {
        // On the way out there is nobody to show them to.
        if (visit.covered && asked[0] == visit.arrivals) return@produceState
        asked[0] = visit.arrivals
        value = if (choices.tasks) withContext(Dispatchers.IO) { Tasks.near(context, visit.now) } else emptyList()
    }
    return tasks
}

/** The way into what is about to begin, or just has, if that is a call. */
suspend fun Context.meeting(now: Long, choices: Choices): Errand? = withContext(Dispatchers.IO) {
    if (!choices.events || !may(Manifest.permission.READ_CALENDAR)) null
    else events(now).firstOrNull { it.link != null && it.by - now < GRACE }?.let { Errand("meeting", null, "Join ${it.title}", link = it.link, at = it.by) }
}

/** Where people meet: Meet, Zoom, Teams, Webex, Whereby and Jitsi. */
private val CALLS = Regex("https://(meet\\.google\\.com|([\\w-]+\\.)?zoom\\.us/(j|my|w)|teams\\.microsoft\\.com/(l/meetup-join|meet)|teams\\.live\\.com/meet|[\\w-]+\\.webex\\.com|whereby\\.com|meet\\.jit\\.si)/[^\\s<>\"]+")

/** One small line that goes with the clock: the date, the time in another town, what is going on, the next alarm, and the next things to be at or to do. */
@Composable
fun Events(visit: Visit, lives: List<Live>, choices: Choices, stage: Stage, palette: () -> Palette) {
    val context = LocalContext.current
    val now = visit.now
    val events = rememberEvents(visit, choices)
    val tasks = rememberTasks(visit, choices)
    val next = remember(events, tasks, now) { (events + tasks).next(now) }
    // Android says when there is another one, and that counts as a new time.
    val alarm = remember(now, choices.alarm) {
        if (choices.alarm) context.getSystemService(AlarmManager::class.java).nextAlarmClock?.takeIf { it.triggerTime - now in 0..TimeUnit.DAYS.toMillis(1) } else null
    }
    val date = if (choices.day == Day.Line) context.date(now, "EEEdMMM") else null
    val world = choices.world?.takeIf { it.differs(now) }
    if (next.isEmpty() && lives.isEmpty() && alarm == null && date == null && world == null || stage.size.height == 0f) return
    val own = Modifier.graphicsLayer { alpha = if (stage.posing) 0f else 1f }
    Layout(
        {
            if (date != null) Part(date, null, stage, palette, visit.air) { context.go(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)) }
            // Once with the name of the town, and once without.
            world?.let {
                val time = context.at(now, it.zone)
                for (town in listOf(it.town, null)) Part(time, town, stage, palette, visit.air, own.semantics { contentDescription = "$time, ${it.town}" }, sign = DrawScope::globe) { context.go(Intent(AlarmClock.ACTION_SHOW_ALARMS)) }
            }
            for (it in lives.take(2)) key(it.key) {
                val image = rememberSign(it.sign, it)
                Part(it.first(now), it.title, stage, palette, visit.air, own, ticks = it.ticks, sign = image?.let { image -> { colour, more -> badge(image, colour, more) } }, act = it::open)
            }
            alarm?.let {
                Part(context.at(it.triggerTime), null, stage, palette, visit.air, own.semantics { contentDescription = "Alarm" }, sign = DrawScope::bell) { context.go(Intent(AlarmClock.ACTION_SHOW_ALARMS)) }
            }
            next.forEachIndexed { i, it ->
                Part(
                    it.at?.let(context::at), it.title, stage, palette, visit.air, if (it.task) own.semantics { contentDescription = "Task" } else own,
                    quiet = i > 0, sign = if (it.task) DrawScope::ring else null,
                ) { context.go(it.open) }
            }
        },
        Modifier.graphicsLayer { stage.withClock(this) },
    ) { all, room ->
        val rest = stage.rest()
        val words = Rect(stage.spot(rest.words.topLeft), stage.spot(rest.words.bottomRight))
        val gap = (16 * stage.dp).toInt()
        val piled = stage.form.rest.piled == 1f
        val least = 10.9f * stage.text
        /** How many of [some] there is room for. */
        fun fit(some: List<Measurable>): Int {
            var x = 0
            return some.count { (x == 0 || words.width.toInt() - x >= least).also { fits -> if (fits) x += it.maxIntrinsicWidth(room.maxHeight) + gap } }
        }
        val named = if (date == null) 0 else 1
        // The name of the town goes if that makes room for something else.
        val spare = if (world == null) null else all[if (!piled && fit(all - all[named]) > fit(all - all[named + 1])) named else named + 1]
        val parts = if (spare == null) all else all - spare
        var x = 0
        // Each takes what it needs. One that would be cut to nothing waits its turn.
        val placed = (if (piled) parts.take(3) else parts).mapIndexedNotNull { i, part ->
            val left = words.width.toInt() - if (piled) 0 else x
            if (!piled && i > 0 && left < least) return@mapIndexedNotNull null
            val it = part.measure(Constraints(maxWidth = left.coerceAtLeast(0)))
            (it to x).also { _ -> x += it.width + gap }
        }
        val away = spare?.measure(Constraints())
        // The whole screen, for a layer lets nothing be seen outside it that has to be cut off.
        layout(room.maxWidth, room.maxHeight) {
            val long = placed.maxOfOrNull { (it, x) -> x + it.width } ?: 0
            val middle = (stage.spot(Offset(rest.middle, 0f)).x - long / 2).coerceIn(words.left, maxOf(words.left, words.right - long))
            val from = lerp(words.left, middle, rest.round)
            placed.forEachIndexed { i, (it, x) ->
                val up = (placed.lastIndex - i) * 2.2f * stage.text * rest.piled
                it.place((from + x * (1 - rest.piled)).roundToInt(), (words.top - it[FirstBaseline] - up).roundToInt())
            }
            // Out of sight, or the weather would still land where it was.
            away?.place(-3 * room.maxWidth, 0)
        }
    }
}

/** One thing on the line: [first] what matters most, then what it is [about], with a [sign] in front. */
@Composable
private fun Part(
    first: String?, about: String?, stage: Stage, palette: () -> Palette, air: Air, modifier: Modifier = Modifier, quiet: Boolean = false, ticks: Boolean = false,
    sign: (DrawScope.(Color, Float) -> Unit)? = null, act: () -> Unit,
) {
    val halo by remember { derivedStateOf { palette().halo } }
    fun colour() = palette().run { if (quiet) this.quiet else text }
    Row(modifier.clickable(null, null, onClick = act).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (sign != null) Canvas(Modifier.padding(end = 6.dp).size(15.dp).edged(air, stage, about) { CanvasDrawScope().draw(this, layoutDirection, Canvas(it), size) { sign(Color.White, 0f) } }) {
            sign(halo.copy(alpha = .3f), 3 * density)
            sign(colour(), 0f)
        }
        var laid by remember { mutableStateOf<TextLayoutResult?>(null) }
        BasicText(
            buildAnnotatedString {
                if (first != null) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, fontFeatureSettings = if (ticks) "tnum" else null)) { append(first) }
                if (first != null && about != null) append("  ")
                if (about != null) append(about)
            },
            Modifier.edged(air, stage, laid) { laid?.multiParagraph?.paint(Canvas(it), Color.White, Shadow.None) }, onTextLayout = { laid = it },
            style = Label.copy(shadow = Shadow(halo, blurRadius = HALO * stage.dp)), overflow = TextOverflow.Ellipsis, softWrap = false, maxLines = 1, color = ::colour,
        )
    }
}

/** Has edges for the weather, too: those of what [draw] draws, for as long as that is about [what]. */
@Composable
private fun Modifier.edged(air: Air, stage: Stage, what: Any?, draw: DrawScope.(android.graphics.Canvas) -> Unit): Modifier {
    val own = remember { Any() }
    val falls = remember { Falls() }
    val edges = remember(what) { arrayOfNulls<Edges>(1) }
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    DisposableEffect(air) { onDispose { air.hits.words -= own } }
    return onPlaced { at[0] = it }.drawWithContent {
        drawContent()
        val it = air.now
        if (!it.touches) {
            air.hits.words -= own
            return@drawWithContent
        }
        val mine = edges[0] ?: Edges.of(size.width, size.height, density) { draw(this) }.also { edges[0] = it }
        air.hits.words[own] = mine to { at[0]?.takeIf { it.isAttached }?.positionInRoot() }
        falls.run { coat(Edge(mine, 0f, 0f, large = .12f), it, stage.airy) }
    }
}

/** Something still to be ticked off. */
private fun DrawScope.ring(colour: Color, more: Float) = drawCircle(colour, size.width * .38f, style = Stroke(size.width * .1f + more))

/** Another app's own sign. What goes round it is the same once more on every side. */
private fun DrawScope.badge(image: ImageBitmap, colour: Color, more: Float) {
    val side = size.width * 1.15f
    if (more == 0f) return sign(image, side, colour)
    for (x in listOf(-1, 1)) for (y in listOf(-1, 1)) sign(image, side, colour.copy(alpha = colour.alpha / 2), center + Offset(x * more / 3, y * more / 3))
}

private fun DrawScope.bell(colour: Color, more: Float) {
    val wide = size.width
    val line = wide * .1f + more
    fun at(x: Float, y: Float) = Offset(x * wide, y * wide)
    drawCircle(colour, wide * .36f, at(.5f, .55f), style = Stroke(line))
    drawPath(Path().apply { moveTo(wide * .5f, wide * .36f); lineTo(wide * .5f, wide * .56f); lineTo(wide * .62f, wide * .64f) }, colour, style = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawLine(colour, at(.06f, .2f), at(.22f, .07f), line, StrokeCap.Round)
    drawLine(colour, at(.94f, .2f), at(.78f, .07f), line, StrokeCap.Round)
}

/** The world, by its middle and one line round it. */
private fun DrawScope.globe(colour: Color, more: Float) {
    val wide = size.width
    val line = Stroke(wide * .1f + more)
    drawCircle(colour, wide * .42f, style = line)
    drawOval(colour, center - Offset(wide * .18f, wide * .42f), Size(wide * .36f, wide * .84f), style = line)
    drawLine(colour, center - Offset(wide * .42f, 0f), center + Offset(wide * .42f, 0f), line.width)
}

/** What time it is [now] in another [zone], and what day if it is not the same as here. */
fun Context.at(now: Long, zone: ZoneId): String {
    val there = Calendar.getInstance(TimeZone.getTimeZone(zone)).apply { timeInMillis = now }
    val clock = DateFormat.getTimeFormat(this).apply { timeZone = there.timeZone }.format(now)
    val here = Calendar.getInstance().apply { timeInMillis = now }
    return if (there[Calendar.DAY_OF_WEEK] == here[Calendar.DAY_OF_WEEK]) clock else "${DateFormat.format("EEE", there)} $clock"
}

fun Context.at(time: Long): String {
    val clock = DateFormat.getTimeFormat(this).format(time)
    return if (DateUtils.isToday(time)) clock else DateFormat.format("EEE ", time).toString() + clock
}
