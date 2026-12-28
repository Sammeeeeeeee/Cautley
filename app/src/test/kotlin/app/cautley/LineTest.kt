package app.cautley

import android.app.Notification
import android.app.PendingIntent
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.content.res.Resources
import android.database.sqlite.SQLiteDatabase
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.widget.RemoteViews
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowBuild
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.util.ReflectionHelpers
import java.util.Locale

/** What stands in the line with the clock: tasks from other apps, and what is going on right now. */
class LineTest : Rig() {
    /** Answers like the app it stands for: with real tables, and with whatever is asked of them. */
    private class Lists(private val from: String, vararg make: String) : ContentProvider() {
        private val all = SQLiteDatabase.create(null).apply { make.forEach(::execSQL) }
        override fun onCreate() = true
        override fun query(uri: Uri, columns: Array<String>?, where: String?, values: Array<String>?, order: String?) = all.rawQuery("$from WHERE $where", values)
        override fun getType(uri: Uri) = null
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, where: String?, values: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, where: String?, of: Array<String>?) = 0
    }

    /** As in Tasks.org 15.14: with an hour there is a second to it, without one it is noon. */
    private fun tasksOrg(vararg tasks: String) {
        install("Tasks", 0xFF1976D2.toInt(), "org.tasks")
        ShadowContentResolver.registerProviderInternal("org.tasks", Lists(
            "SELECT * FROM tasks LEFT JOIN caldav_tasks ON cd_task = _id LEFT JOIN caldav_lists ON cdl_uuid = cd_calendar",
            "CREATE TABLE tasks (_id INTEGER, title TEXT, dueDate INTEGER, completed INTEGER, deleted INTEGER)",
            "CREATE TABLE caldav_tasks (cd_id INTEGER, cd_task INTEGER, cd_calendar TEXT, cd_deleted INTEGER)",
            "CREATE TABLE caldav_lists (cdl_id INTEGER, cdl_uuid TEXT, cdl_name TEXT)",
            *tasks.map { "INSERT INTO tasks VALUES ($it)" }.toTypedArray(),
        ))
    }

    /** As in OpenTasks 1.4: a day is midnight in Greenwich. */
    private fun openTasks(vararg tasks: String) {
        install("OpenTasks", 0xFF2E7D32.toInt(), "org.dmfs.tasks")
        ShadowContentResolver.registerProviderInternal("org.dmfs.tasks", Lists(
            "SELECT * FROM instances",
            "CREATE TABLE instances (_id INTEGER, title TEXT, instance_due INTEGER, is_allday INTEGER, is_closed INTEGER, visible INTEGER, distance_from_current INTEGER)",
            *tasks.map { "INSERT INTO instances VALUES ($it)" }.toTypedArray(),
        ))
    }

    private fun near() = Tasks.near(app, NOON).sortedBy(Next::by).map { it.title to it.at }
    private fun comes(title: String) = rule.waitUntil(20_000) { settle(); rule.onAllNodes(hasText(title, true)).fetchSemanticsNodes().isNotEmpty() }
    private fun settings() {
        rule.onRoot().performTouchInput { longClick(Offset(centerX, height * .15f)) }
        settle()
    }
    private fun switch(name: String) = rule.onNode(hasText(name) and isToggleable())

    @Test
    fun `a task joins the calendar, and opens in its app`() {
        tasksOrg("7, 'Water the plants', ${NOON + HOUR + 1000}, 0, 0", "8, 'Buy milk', $TODAY, 0, 0")
        shadowOf(app).grantPermissions(Tasks.TasksOrg.leave)
        restart()
        comes("Water the plants")
        shot("tasks")
        assertEquals(listOf("Water the plants" to NOON + HOUR + 1000, "Buy milk" to null), near())
        find("Task").performClick()
        settle()
        shadowOf(app).nextStartedActivity.run { assertEquals(listOf(Intent.ACTION_VIEW, "content://org.tasks/tasks/7", "org.tasks"), listOf(action, dataString, `package`)) }
        choices.tasks = false
        rule.waitUntil(20_000) { settle(); rule.onAllNodes(hasContentDescription("Task")).fetchSemanticsNodes().isEmpty() }
        rule.onNode(hasText("Lunch with Alex", true)).assertExists()
    }

    @Test
    fun `only what is left to do by tomorrow comes next, and what is late today stays`() {
        tasksOrg(
            "1, 'Done', ${NOON + HOUR + 1000}, $NOON, 0", "2, 'Deleted', ${NOON + HOUR + 1000}, 0, $NOON", "3, '  ', ${NOON + HOUR + 1000}, 0, 0",
            "4, 'Late', ${NOON - HOUR + 1000}, 0, 0", "5, 'Today', $TODAY, 0, 0", "6, 'Yesterday', ${TODAY - 24 * HOUR}, 0, 0", "9, 'Soon', ${NOON + 2 * HOUR + 1000}, 0, 0",
        )
        openTasks(
            "11, 'Tea', ${NOON + HOUR}, 0, 0, 1, 0", "12, 'Sunday', $MIDNIGHT, 1, 0, 1, 0", "13, 'Closed', ${NOON + HOUR}, 0, 1, 1, -1",
            "14, 'Hidden list', ${NOON + HOUR}, 0, 0, 0, 0", "15, 'Tea', ${NOON + 25 * HOUR}, 0, 0, 1, 1",
        )
        choices.events = false
        // Neither may be read yet.
        assertEquals(emptyList<Any>(), near())
        shadowOf(app).grantPermissions(Tasks.TasksOrg.leave, Tasks.OpenTasks.leave)
        val end = MIDNIGHT + 23 * HOUR - 1
        assertEquals(
            listOf("Tea" to NOON + HOUR, "Soon" to NOON + 2 * HOUR + 1000, "Sunday" to end, "Late" to end, "Today" to end),
            Tasks.near(app, NOON).filter { it.by > NOON }.sortedBy(Next::by).map { it.title to it.by },
        )
        restart()
        comes("Tea")
        rule.onNode(hasText("Soon", true)).assertExists()
        rule.onNode(hasText("Late", true)).assertDoesNotExist()
    }

    @Test
    fun `tasks are only offered with an app that has any`() {
        start()
        settings()
        switch("Tasks").assertDoesNotExist()
        tasksOrg()
        restart()
        settings()
        shot("switches")
        switch("Tasks").assertIsOff()
        shadowOf(app).grantPermissions(Tasks.TasksOrg.leave)
        restart()
        settings()
        switch("Tasks").assertIsOn()
        for (name in listOf("Tasks", "Live updates", "About")) rule.onNode(hasText(name)).performScrollTo()
    }

    private fun says(title: String, short: String?, live: Boolean = true) = Notification.Builder(app, "a").setSmallIcon(Icon.createWithResource(app, R.drawable.ic_c)).setContentTitle(title)
        .setContentIntent(PendingIntent.getActivity(app, title.hashCode(), Intent("open.$title"), PendingIntent.FLAG_IMMUTABLE))
        .setShortCriticalText(short).setOngoing(true).build().apply { if (live) flags = flags or Notification.FLAG_PROMOTED_ONGOING }

    @Suppress("DEPRECATION")
    private fun from(app: String, id: Int, what: Notification) = StatusBarNotification(app, app, id, null, 10_100, 0, 0, what, Process.myUserHandle(), NOON)

    @Test
    fun `a Live Update stands with the date until it is over`() {
        val ears = Robolectric.buildService(Notices::class.java).create().get()
        shadowOf(ears).run {
            addActiveNotification(from("app.maps", 1, says("Your driver is near", "4 min")))
            addActiveNotification(from("app.phone", 2, says("Copying files", null, live = false)))
        }
        start()
        ears.onListenerConnected()
        comes("Your driver")
        // Its sign comes from the app, which takes a moment.
        repeat(20) { Thread.sleep(20); settle() }
        shot("live")
        assertEquals(listOf("Your driver is near"), Notices.lives.map(Live::title))
        rule.onNode(hasText("4 min  Your driver is near")).performClick()
        settle()
        assertEquals("open.Your driver is near", shadowOf(app).nextStartedActivity.action)

        // A newer one takes the place of the last, and stays where that was.
        for (it in listOf(from("app.browser", 3, says("Washing", null)), from("app.maps", 1, says("Your driver is here", "Now")))) {
            shadowOf(ears).addActiveNotification(it)
            ears.onNotificationPosted(it)
        }
        settle()
        assertEquals(listOf("Your driver is here", "Washing"), Notices.lives.map(Live::title))

        // An app that is hidden is not given away.
        val apps = own<Apps>("apps")
        done { apps.hide(apps.named.first { it.name == "Maps" }, true) }
        settle()
        rule.onNode(hasText("Your driver", true)).assertDoesNotExist()
        rule.onNode(hasText("Washing", true)).assertExists()
        // Nor before it is known what is hidden.
        assertEquals(emptyList<Live>(), Apps(app, choices).lives)
        restart()
        comes("Washing")
        rule.onNode(hasText("Your driver", true)).assertDoesNotExist()

        ears.onNotificationRemoved(from("app.browser", 3, says("Washing", null)))
        settle()
        rule.onNode(hasText("Washing", true)).assertDoesNotExist()
        ears.onListenerDisconnected()
    }

    /** As Samsung's clock sends it: Android does not mark it, and the time is in a view of its own. */
    private fun timer(does: String) = Notification.Builder(app, "a").setSmallIcon(Icon.createWithResource(app, R.drawable.ic_c)).setContentTitle("Timer").setOngoing(true)
        .addAction(Notification.Action.Builder(null, "Cancel", null).build()).addAction(Notification.Action.Builder(null, does, null).build())
        .addExtras(Bundle().apply {
            putInt("android.ongoingActivityNoti.style", 1)
            fun own(name: String, kind: String) = Resources.getSystem().getIdentifier(name, kind, "android")
            putParcelable("android.ongoingActivityNoti.chronometerRemoteView", RemoteViews(app.packageName, own("notification_template_part_chronometer", "layout")).apply {
                setChronometer(own("chronometer", "id"), SystemClock.elapsedRealtime() + 272_900, null, true)
                setChronometerCountDown(own("chronometer", "id"), true)
            })
        }).build()

    /** An app that came with a phone of Samsung. */
    private fun samsung() {
        ShadowBuild.setManufacturer("samsung")
        install("Clock", 0)
        shadowOf(app.packageManager).getInternalMutablePackageInfo("app.clock").applicationInfo!!.run { flags = flags or ApplicationInfo.FLAG_SYSTEM }
    }

    @Test
    fun `only what came with a Samsung phone can say it Samsung's way`() {
        fun live(from: String) = Live.of(from(from, 1, timer("Pause")), app)
        install("Clock", 0)
        assertNull(live("app.clock"))
        ShadowBuild.setManufacturer("samsung")
        assertNull(live("app.clock"))
        samsung()
        assertEquals("Timer", live("app.clock")?.title)
        assertTrue(live("app.clock")!!.ticks)
        assertNull(live("app.maps"))
        assertNull(live("app.nowhere"))
        // One that Android marks is shown, but what only Samsung knows of is left alone.
        val marked = Live.of(from("app.maps", 1, timer("Pause").apply { flags = flags or Notification.FLAG_PROMOTED_ONGOING }), app)
        assertEquals("Timer" to false, marked?.title to marked?.ticks)
    }

    /** What pauses, what stops and what goes on, as Android's own clock says it. */
    @Test
    fun `a button that pauses is known in other languages`() {
        val said = """
            en Pause Stop Resume Reset
            de Pausieren Anhalten Fortsetzen Zurücksetzen
            fr Interrompre Arrêter Reprendre Réinitialiser
            es Pausar Detener Reanudar Reiniciar
            it Pausa Interrompi Riprendi Azzera
            pl Wstrzymaj Stop Wznów Resetuj
            nl Pauzeren Stoppen Hervatten Resetten
            sv Pausa Stopp Återuppta Avbryt
            fi Keskeytä Pysäytä Jatka Nollaa
            tr Duraklat Durdur Devam Sıfırla
            ru Приостановить Стоп Продолжить Сбросить
            uk Призупинити Зупинити Відновити Скинути
            ja 一時停止 停止 再開 リセット
            ko 일시중지 중지 계속 초기화
            zh 暂停 停止 继续 重置
            ar إيقاف توقف استئناف إلغاء
            iw השהה עצור המשך איפוס
        """.trimIndent().lines().map { it.split(" ") }
        for ((tongue, pause, stop, resume, reset) in said) {
            val there = app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(tongue)) })
            assertEquals(tongue, listOf(true, true, false, false), listOf(pause, stop, resume, reset).map { stops(it, there) })
        }
        assertTrue(stops("일시정지", app))
    }

    @Test
    fun `the timer of a Samsung phone counts down`() {
        samsung()
        val ears = Robolectric.buildService(Notices::class.java).create().get()
        val group = timer("Pause").apply { flags = flags or Notification.FLAG_GROUP_SUMMARY }
        shadowOf(ears).run {
            addActiveNotification(from("app.clock", 1, group))
            addActiveNotification(from("app.clock", 2, timer("Pause")))
        }
        start()
        ears.onListenerConnected()
        comes("Timer")
        shot("timer")
        assertEquals(1, Notices.lives.size)
        fun left() = rule.onNode(hasText("Timer", true)).fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        val first = left()
        assertTrue(first, first.matches(Regex("04:3[0-2]  Timer")))
        rule.waitUntil(5_000) { settle(); left() != first }
        assertTrue(left(), left().matches(Regex("04:[23][0-9]  Timer")))
        // While it stands still, nobody knows for how long.
        ears.onNotificationPosted(from("app.clock", 2, timer("Resume")))
        settle()
        assertEquals("Timer", left())
        ears.onListenerDisconnected()
    }

    @Test
    fun `what counts is said by the second, and what the phone does not mark is shown`() {
        fun counts(down: Boolean, at: Long) = Notification.Builder(app, "a").setSmallIcon(Icon.createWithResource(app, R.drawable.ic_c)).setContentTitle("Egg").setOngoing(true)
            .setUsesChronometer(true).setChronometerCountDown(down).setWhen(Visit().now + at).build()
        fun live(what: Notification) = Live.of(from("app.clock", 1, what), app)
        val asked = counts(true, 60_000).apply { extras.putBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING, true) }
        assertEquals("Egg", live(asked)?.title)
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT_FULL", Build.VERSION_CODES_FULL.BAKLAVA_1)
        assertNull(live(asked))
        ShadowBuild.setManufacturer("samsung")
        assertEquals("Egg", live(asked)?.title)
        assertNull(live(counts(true, 60_000)))
        fun said(down: Boolean, by: Long) = Count(Visit().now + by, down).said()
        assertEquals("01:05", said(true, 65_900))
        assertEquals("1:01:05", said(false, -3_665_900))
        assertNull(said(true, -1_000))
    }

    @Test
    fun `switched off, what a Live Update says is not even kept`() {
        val ears = Robolectric.buildService(Notices::class.java).create().get()
        shadowOf(ears).addActiveNotification(from("app.maps", 1, says("Your driver is near", "4 min")))
        start()
        choices.live = false
        ears.onListenerConnected()
        assertEquals(0, Notices.lives.size)
        settle()
        choices.live = true
        settle()
        assertEquals(1, Notices.lives.size)
        choices.live = false
        settle()
        assertEquals(0, Notices.lives.size)
        ears.onListenerDisconnected()
    }

    private companion object {
        const val HOUR = 3_600_000L
        /** 21 June 2026, midnight in Greenwich and noon in London. */
        const val MIDNIGHT = 1_782_000_000_000L
        const val TODAY = MIDNIGHT + 11 * HOUR
    }
}
