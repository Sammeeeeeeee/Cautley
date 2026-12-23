package app.cautley

import android.Manifest
import android.app.AlarmManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class Event(val id: Long, val title: String, val begin: Long, val end: Long)

fun Context.may(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/** The next two things in the calendar, up to a day ahead. */
private fun Context.nextEvents(now: Long): List<Event> = runCatching {
    val from = now - TimeUnit.MINUTES.toMillis(15)
    val span = CalendarContract.Instances.CONTENT_URI.buildUpon()
        .also { ContentUris.appendId(it, from) }
        .also { ContentUris.appendId(it, now + TimeUnit.DAYS.toMillis(1)) }
        .build()
    contentResolver.query(
        span,
        arrayOf(
            CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
        ),
        "${CalendarContract.Instances.ALL_DAY}=0 AND ${CalendarContract.Instances.VISIBLE}=1 AND " +
            "${CalendarContract.Instances.BEGIN}>=$from AND ${CalendarContract.Instances.SELF_ATTENDEE_STATUS}!=" +
            CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED,
        null, CalendarContract.Instances.BEGIN,
    )?.use { row ->
        buildList<Event> {
            while (size < 2 && row.moveToNext()) {
                val title = row.getString(1)?.trim().orEmpty()
                // The same thing often sits in two calendars.
                if (title.isNotEmpty() && none { it.title == title && it.begin == row.getLong(2) })
                    add(Event(row.getLong(0), title, row.getLong(2), row.getLong(3)))
            }
        }
    }
}.getOrNull().orEmpty()

/** One small line standing on the clock: the next alarm, and the next things in the calendar. */
@Composable
fun Events(now: Long, visits: Int, choices: Choices, stage: Stage, palette: Palette) {
    val context = LocalContext.current
    var events by remember { mutableStateOf(emptyList<Event>()) }
    var alarm by remember { mutableStateOf<AlarmManager.AlarmClockInfo?>(null) }
    LaunchedEffect(now, visits, choices.events, choices.alarm) {
        alarm = if (choices.alarm) context.getSystemService(AlarmManager::class.java).nextAlarmClock?.takeIf { it.triggerTime - now in 0..TimeUnit.DAYS.toMillis(1) } else null
        events = if (choices.events && context.may(Manifest.permission.READ_CALENDAR)) withContext(Dispatchers.IO) { context.nextEvents(now) } else emptyList()
    }
    val date = if (choices.day == Day.Line) context.date(now, "EEEdMMM") else null
    if (events.isEmpty() && alarm == null && date == null || stage.size.height == 0f) return
    val style = Label.copy(color = palette.text)
    Layout(
        {
            date?.let {
                BasicText(
                    it, Modifier.clickable(null, null) { context.go(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)) }.padding(vertical = 8.dp),
                    style.copy(fontWeight = FontWeight.SemiBold), softWrap = false, maxLines = 1,
                )
            }
            alarm?.let {
                val time = context.at(it.triggerTime)
                Row(
                    Modifier.semantics { contentDescription = "Alarm" }
                        .clickable(null, null) { context.go(Intent(AlarmClock.ACTION_SHOW_ALARMS)) }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Canvas(Modifier.size(15.dp)) { bell(palette.text) }
                    BasicText(time, Modifier.padding(start = 6.dp), style.copy(fontWeight = FontWeight.SemiBold), softWrap = false, maxLines = 1)
                }
            }
            events.forEachIndexed { i, event ->
                BasicText(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(context.at(event.begin)) }
                        append("  ${event.title}")
                    },
                    Modifier
                        .clickable(null, null) {
                            context.go(
                                Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.id))
                                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.begin)
                                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.end),
                            )
                        }
                        .padding(vertical = 8.dp),
                    if (i == 0) style else style.copy(color = palette.quiet),
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                    maxLines = 1,
                )
            }
        },
        Modifier.graphicsLayer { stage.withClock(this) },
    ) { parts, room ->
        val gap = (16 * stage.dp).toInt()
        val along = if (stage.face.tall) stage.clock else Rect(MARGIN * stage.dp, 0f, stage.size.width - MARGIN * stage.dp, 0f)
        var x = along.left.toInt()
        val end = (along.right - stage.beside).toInt()
        // Each takes what it needs. One that would be cut to nothing waits its turn.
        val placed = parts.mapIndexedNotNull { i, part ->
            if (i > 0 && end - x < 120 * stage.dp) return@mapIndexedNotNull null
            val it = part.measure(Constraints(maxWidth = (end - x).coerceAtLeast(0)))
            (it to x).also { _ -> x += it.width + gap }
        }
        layout(room.maxWidth, placed.maxOfOrNull { it.first.height } ?: 0) {
            val under = stage.face == Face.Corner
            placed.forEach { (it, x) -> it.place(x, (if (under) stage.clock.bottom + 8 * stage.dp else stage.perch - it.height).toInt()) }
        }
    }
}

private fun DrawScope.bell(colour: Color) {
    val wide = size.width
    val line = wide * .1f
    fun at(x: Float, y: Float) = Offset(x * wide, y * wide)
    drawCircle(colour, wide * .36f, at(.5f, .55f), style = Stroke(line))
    drawPath(Path().apply { moveTo(wide * .5f, wide * .36f); lineTo(wide * .5f, wide * .56f); lineTo(wide * .62f, wide * .64f) }, colour, style = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawLine(colour, at(.06f, .2f), at(.22f, .07f), line, StrokeCap.Round)
    drawLine(colour, at(.94f, .2f), at(.78f, .07f), line, StrokeCap.Round)
}

private fun Context.at(time: Long): String {
    val clock = DateFormat.getTimeFormat(this).format(time)
    return if (DateUtils.isToday(time)) clock else DateFormat.format("EEE ", time).toString() + clock
}
