package app.cautley

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.job.JobScheduler
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.database.MatrixCursor
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import android.provider.CalendarContract
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowUsageStatsManager.EventBuilder
import java.io.File

/** What is likely to be done next stands above the search bar, and above the dock if it is all but certain. */
class ErrandsTest : Rig() {
    private val apps: Apps get() = own("apps")
    private val file get() = File(app.filesDir, "errands")
    private val ears by lazy { Robolectric.buildService(Notices::class.java).create().get() }
    private fun owner(name: String) = Notices.owner("app.${name.lowercase()}", Process.myUserHandle())
    private fun names() = apps.errands.map(Errand::name)

    override fun prepare() {
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationListenerAccessGranted(ComponentName(app, Notices::class.java), true)
        shadowOf(app.getSystemService(LauncherApps::class.java)).setHasShortcutHostPermission(true)
        for ((of, id, label) in listOf(Triple("Messages", "sam", "Sam"), Triple("Messages", "alex", "Alex"), Triple("Maps", "home", "Go home"), Triple("Browser", "tab", "New tab"), Triple("Camera", "selfie", "Take a selfie"), Triple("Phone", "mum", "Call Mum")))
            shadowOf(app.getSystemService(LauncherApps::class.java)).addDynamicShortcut(
                ShortcutInfo.Builder(app.createPackageContext("app.${of.lowercase()}", 0), id).setShortLabel(label).setIntent(Intent("open.$id"))
                    .setActivity(ComponentName("app.${of.lowercase()}", "app.${of.lowercase()}.Main")).build(),
            )
        app.getSharedPreferences("home", 0).edit().putBoolean("errands", true).commit()
    }

    private fun says(who: String, from: String = "Messages", id: Int = who.hashCode(), at: Long = Visit().now, mine: Boolean = false) = StatusBarNotification(
        "app.${from.lowercase()}", "app.${from.lowercase()}", id, null, 10_100, 0, 0,
        Notification.Builder(app, "a").setSmallIcon(Icon.createWithResource(app, R.drawable.ic_c)).setContentTitle(who).setContentText("Hi").setCategory(Notification.CATEGORY_MESSAGE).setWhen(at)
            .setContentIntent(PendingIntent.getActivity(app, id, Intent("open.$who"), PendingIntent.FLAG_IMMUTABLE)).apply {
                if (mine) setStyle(Notification.MessagingStyle(Person.Builder().setName("Me").build()).addMessage("Hi", at - 60_000, Person.Builder().setName(who).build()).addMessage("Ho", at, null as Person?))
            }.build(),
        Process.myUserHandle(), minOf(at, Visit().now),
    )

    private fun rest() = repeat(4) { settle(); Thread.sleep(50) }

    private fun begin(vararg first: StatusBarNotification) {
        for (it in first) shadowOf(ears).addActiveNotification(it)
        start()
        ears.onListenerConnected()
        rule.waitUntil(20_000) { settle(); apps.dock.isNotEmpty() && names().containsAll(first.map { it.notification.extras.getString(Notification.EXTRA_TITLE) }) }
        rest()
    }

    private fun comes(it: StatusBarNotification) {
        shadowOf(ears).addActiveNotification(it)
        ears.onNotificationPosted(it)
        rest()
    }

    /** Whoever wrote at these times got an answer two minutes later, or somebody else did. */
    private fun before(who: String, right: List<Boolean>) = file.writeText(right.flatMapIndexed { i, it ->
        val at = NOON - (right.size - i) * 7_200_000L
        listOf("came\t$at\t$at\t0\t${Uri.encode("${owner("Messages")}|$who")}", "did\t${at + 120_000}\t${at + 150_000}\t60\t${Uri.encode("${owner("Messages")}|${if (it) who else "Kim"}")}")
    }.joinToString("\n"))

    private fun list() {
        rule.onRoot().performTouchInput { swipeUp(height * .6f, height * .1f, 200) }
        rule.mainClock.advanceTimeBy(2000)
        settle()
    }

    private fun opened() = generateSequence { shadowOf(app).nextStartedActivity }.toList()

    @Test
    fun `above the search bar stands what is likely to be done next`() {
        before("Robin", List(6) { true })
        begin(says("Robin"), says("Dad", at = NOON - 3_600_000))
        assertEquals("Robin", names().first())
        assertTrue("${names()}", "Dad" in names() && "Go home" in names())
        // Nobody asked for more on the home screen: six times is not enough.
        find("Robin, Messages").assertDoesNotExist()
        list()
        shot("pills")
        find("Robin, Messages").assertIsDisplayed()
        find("Robin, Messages").performTouchInput { swipeLeft(right, left - 600f, 200) }
        settle()
        shot("pills_along")
        // It has gone sideways, and nothing else has.
        find("Robin, Messages").assertExists()
        assertEquals(0, opened().size)
        find("Go home, Maps").performScrollTo().performClick()
        rest()
        assertEquals("open.home", opened().last().action)
        back()
        assertTrue(file.readText(), file.readLines().any { it.startsWith("did") && it.endsWith("%7Chome") })
    }

    @Test
    fun `typing takes them away`() {
        begin(says("Robin"))
        list()
        find("Robin, Messages").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).performTextInput("ma")
        rule.mainClock.advanceTimeBy(1500)
        settle()
        shot("pills_typed")
        find("Robin, Messages").assertDoesNotExist()
    }

    /** Goes away, and comes back. */
    private fun back(at: Long = Visit().now) {
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        SystemClock.setCurrentTimeMillis(at)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rest()
    }

    @Test
    fun `whoever always gets an answer stands above the dock, for a while`() {
        before("Robin", List(11) { it != 5 })
        begin(says("Dad"))
        find("Dad, Messages").assertDoesNotExist()
        shot("hint_before")
        comes(says("Robin"))
        rule.mainClock.advanceTimeBy(1500)
        settle()
        shot("hint")
        find("Robin, Messages").assertIsDisplayed()
        fun left() = find("Robin, Messages").fetchSemanticsNode().boundsInRoot.left
        val dock = SIDE * rule.density.density
        assertEquals(dock, left(), 1f)
        // In the list only the one above the search bar is there.
        list()
        rule.onAllNodes(hasContentDescription("Robin, Messages")).assertCountEquals(1)
        assertEquals(dock, left(), 1f)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
        back(NOON + 11 * 60_000)
        rule.mainClock.advanceTimeBy(1500)
        settle()
        find("Robin, Messages").assertDoesNotExist()
        comes(says("Robin"))
        rule.mainClock.advanceTimeBy(1500)
        settle()
        tap("Robin, Messages")
        assertEquals("open.Robin", opened().last().action)
    }

    @Test
    fun `eight times out of ten is not enough`() {
        before("Robin", List(12) { it != 5 && it != 9 })
        begin(says("Robin"))
        rule.mainClock.advanceTimeBy(1500)
        settle()
        find("Robin, Messages").assertDoesNotExist()
    }

    @Test
    fun `what is hidden is neither shown nor written down`() {
        before("Robin", List(12) { true })
        begin(says("Robin"))
        assertTrue("Robin" in file.readText())
        done { apps.hide(apps.named.first { it.name == "Messages" }, true) }
        rest()
        assertFalse("${names()}", "Robin" in names() || "Sam" in names())
        assertFalse(file.readText(), "Robin" in file.readText())
        find("Robin, Messages").assertDoesNotExist()
        comes(says("Dad"))
        assertFalse("Dad" in names() || "Dad" in file.readText())
    }

    @Test
    fun `whoever has had an answer waits no longer`() {
        begin(says("Robin"), says("Dad"))
        ears.onNotificationRemoved(says("Dad"), null, NotificationListenerService.REASON_CLICK)
        comes(says("Robin", mine = true))
        assertEquals(emptyList<Call>(), Notices.calls)
        back(NOON + 60_000)
        val did = file.readLines().filter { it.startsWith("did") }
        assertEquals("$did", 2, did.size)
        assertTrue("$did", did.any { "Dad" in it } && did.any { "Robin" in it })
        // Swept away is not answered.
        comes(says("Kim"))
        ears.onNotificationRemoved(says("Kim"), null, NotificationListenerService.REASON_CANCEL)
        back(NOON + 120_000)
        assertFalse(file.readLines().any { it.startsWith("did") && "Kim" in it })
    }

    @Test
    fun `switched off, there is nothing, and nothing is written down`() {
        begin(says("Robin"))
        val had = file.readText()
        assertNotNull(app.getSystemService(JobScheduler::class.java).getPendingJob(1))
        done { apps.plan(false) }
        rest()
        assertEquals(emptyList<String>(), names())
        assertEquals(emptyList<Call>(), Notices.calls)
        comes(says("Dad"))
        back(NOON + 60_000)
        assertEquals(had, file.readText())
        assertNull(app.getSystemService(JobScheduler::class.java).getPendingJob(1))
        list()
        rule.onNode(hasContentDescription("Robin", true)).assertDoesNotExist()
    }

    /** Eight minutes from now, over there. */
    private class Meeting(val at: Long) : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, columns: Array<String>?, where: String?, values: Array<String>?, order: String?) = MatrixCursor(columns).apply {
            addRow(arrayOf<Any?>(1L, "Stand-up", at, at + 900_000, "Room 4", "Come along: https://us02web.zoom.us/j/8412?pwd=a.1 or not").copyOf(columns!!.size))
        }
        override fun getType(uri: Uri) = null
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, where: String?, values: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, where: String?, of: Array<String>?) = 0
    }

    @Test
    fun `a call about to begin comes first`() {
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName("app.browser", "app.browser.Main"))
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, Meeting(NOON + 8 * 60_000))
        begin(says("Robin"))
        assertEquals("Join Stand-up", names().first())
        list()
        shot("pills_join")
        tap("Join Stand-up")
        assertEquals("https://us02web.zoom.us/j/8412?pwd=a.1", opened().last().dataString)
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, Meeting(NOON + 40 * 60_000))
        back(NOON + 60_000)
        assertFalse("${names()}", names().any { "Join" in it })
    }

    @Test
    fun `an app says what was used in it, but only while it was in front`() {
        fun event(at: Long, what: Int, name: String, id: String? = null) = EventBuilder.buildEvent().setTimeStamp(at).setPackage(name).setEventType(what).setShortcutId(id).build()
        shadowOf(app.getSystemService(UsageStatsManager::class.java)).run {
            addEvent(event(NOON - 5000, UsageEvents.Event.SHORTCUT_INVOCATION, "app.messages", "sam"))
            addEvent(event(NOON - 4000, UsageEvents.Event.ACTIVITY_RESUMED, "app.messages"))
            addEvent(event(NOON - 3000, UsageEvents.Event.SHORTCUT_INVOCATION, "app.messages", "alex"))
            addEvent(event(NOON - 2000, UsageEvents.Event.SCREEN_NON_INTERACTIVE, "android"))
            addEvent(event(NOON - 1000, UsageEvents.Event.SHORTCUT_INVOCATION, "app.messages", "sam"))
        }
        val seen = app.getSystemService(UsageStatsManager::class.java).queryEvents(NOON - 10_000, NOON).done()
        assertEquals(listOf("${owner("Messages")}|alex"), seen.map(Moment::id))
    }

    @Test
    fun `one chat is one, however many tell of it`() {
        fun at(id: String, minute: Int) = Moment(id, NOON + minute * 60_000L, NOON + minute * 60_000L + 30_000)
        val kept = Diary(listOf(at("a", 0), at("a", 1), at("a", 4), at("b", 5), at("a", 6), at("x", 7)), listOf(at("a", 0), at("a", 0), at("b", 2))).kept { it.id != "x" }
        assertEquals(listOf("a", "b", "a"), kept.did.map(Moment::id))
        assertEquals(NOON + 4 * 60_000L + 30_000, kept.did.first().until)
        assertEquals(listOf("a", "b"), kept.came.map(Moment::id))
    }

    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w360dp-h780dp-xxhdpi")
    fun `on a phone that is read from the right they are where they are drawn`() {
        begin(says("Robin"))
        list()
        shot("pills_rtl")
        val first = find("Robin, Messages").fetchSemanticsNode().boundsInRoot
        assertTrue("$first", first.left < rule.onRoot().fetchSemanticsNode().size.width * .15f)
    }
}
