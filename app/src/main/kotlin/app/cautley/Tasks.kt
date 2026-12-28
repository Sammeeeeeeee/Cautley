package app.cautley

import android.content.Context
import android.content.Intent
import android.database.Cursor
import androidx.core.net.toUri
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit

/** The apps that let others read what is on their list, each with a permission of its own. */
enum class Tasks(
    val app: String, val leave: String,
    /** Where its tasks are, which of them are not done yet, and when they are due. */
    private val list: String, private val undone: String, private val due: String,
    /** Where one of them opens. */
    private val one: String,
    /** The day it is due, if it has no hour. */
    private val day: Cursor.(Long) -> LocalDate?,
) {
    OpenTasks(
        "org.dmfs.tasks", "org.dmfs.permission.READ_TASKS",
        "content://org.dmfs.tasks/instances", "is_closed=0 AND visible=1 AND distance_from_current=0", "instance_due", "content://org.dmfs.tasks/instances",
        { due -> if (getInt(getColumnIndexOrThrow("is_allday")) == 1) Instant.ofEpochMilli(due).atZone(ZoneOffset.UTC).toLocalDate() else null },
    ),
    TasksOrg(
        "org.tasks", "org.tasks.permission.READ_TASKS",
        "content://org.tasks/todoagenda", "completed=0 AND deleted=0", "dueDate", "content://org.tasks/tasks",
        // A due date with an hour has a second to it.
        { due -> if (due % TimeUnit.MINUTES.toMillis(1) == 0L) Instant.ofEpochMilli(due).atZone(ZoneId.systemDefault()).toLocalDate() else null },
    );

    /** What is due around [now], whichever time zone that is in, and up to so many days [ahead]. */
    fun near(context: Context, now: Long, ahead: Long): List<Next> = runCatching {
        val around = listOf(-2L, ahead).map { "${now + TimeUnit.DAYS.toMillis(it)}" }
        context.contentResolver.query(list.toUri(), null, "$undone AND $due BETWEEN ? AND ?", around.toTypedArray(), null)?.use { row ->
            generateSequence { row.takeIf(Cursor::moveToNext) }.mapNotNull { read(it, now) }.toList()
        }
    }.getOrNull().orEmpty()

    /** Without an hour, or once that has gone by, it can still be done until the day is over. */
    private fun read(row: Cursor, now: Long): Next? {
        val title = row.getString(row.getColumnIndexOrThrow("title"))?.trim()?.ifEmpty { null } ?: return null
        val due = row.getLong(row.getColumnIndexOrThrow(due))
        val zone = ZoneId.systemDefault()
        val day = row.day(due)
        val over = (day ?: Instant.ofEpochMilli(due).atZone(zone).toLocalDate()).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
        val open = Intent(Intent.ACTION_VIEW, "$one/${row.getLong(row.getColumnIndexOrThrow("_id"))}".toUri()).setPackage(app)
        return Next(title, due.takeIf { day == null }, if (day == null && due >= now) due else over, open, true)
    }

    companion object {
        fun here(context: Context) = entries.filter { context.has(it.app) }
        fun near(context: Context, now: Long, ahead: Long = 2) = entries.filter { context.may(it.leave) }.flatMap { it.near(context, now, ahead) }
    }
}

fun Context.has(app: String) = runCatching { packageManager.getPackageInfo(app, 0) }.isSuccess
