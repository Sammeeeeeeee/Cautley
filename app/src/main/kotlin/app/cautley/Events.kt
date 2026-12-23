package app.cautley

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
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

/** One small line standing on the clock. */
@Composable
fun Events(now: Long, visits: Int, on: Boolean, stage: Stage, palette: Palette) {
    val context = LocalContext.current
    var events by remember { mutableStateOf(emptyList<Event>()) }
    LaunchedEffect(now, visits, on) {
        events = if (on && context.may(Manifest.permission.READ_CALENDAR)) withContext(Dispatchers.IO) { context.nextEvents(now) } else emptyList()
    }
    if (events.isEmpty() || stage.size.height == 0f) return
    val style = Label.copy(color = palette.text)
    Row(
        Modifier
            .graphicsLayer { stage.withClock(this) }
            .layout { measurable, constraints ->
                val it = measurable.measure(constraints)
                layout(it.width, it.height) { it.place(0, (stage.clock.top - 8 * stage.dp - it.height).toInt()) }
            }
            .padding(start = Dp(stage.clock.left / stage.dp))
            .width(Dp(stage.clock.width / stage.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        events.forEachIndexed { i, event ->
            BasicText(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(context.at(event.begin)) }
                    append("  ${event.title}")
                },
                // The first takes what it needs. The second makes do with the rest, or waits its turn.
                Modifier
                    .then(if (i == 0) Modifier else Modifier.weight(1f, fill = false).layout { text, room ->
                        val it = text.measure(room)
                        layout(it.width, it.height) { if (room.maxWidth > 120 * stage.dp) it.place(0, 0) }
                    })
                    .clickable(null, null) {
                        context.go(
                            Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.id))
                                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.begin)
                                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.end),
                        )
                    }
                    .padding(end = 16.dp, top = 8.dp, bottom = 8.dp),
                if (i == 0) style else style.copy(color = palette.quiet),
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
                maxLines = 1,
            )
        }
    }
}

private fun Context.at(time: Long): String {
    val clock = DateFormat.getTimeFormat(this).format(time)
    return if (DateUtils.isToday(time)) clock else DateFormat.format("EEE ", time).toString() + clock
}
