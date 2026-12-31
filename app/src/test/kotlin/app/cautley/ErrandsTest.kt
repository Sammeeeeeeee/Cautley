package app.cautley

import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsNotDisplayed
import android.content.ClipboardManager
import android.content.ClipDescription
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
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
import android.os.Bundle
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

/** What is likely to be done next stands above the search bar, and above the dock if it can hardly wait. */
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

    private fun says(who: String, text: String = "Hi", from: String = "Messages", id: Int = who.hashCode(), at: Long = Visit().now, mine: Boolean = false, group: Boolean = false, reply: Boolean = true) = StatusBarNotification(
        "app.${from.lowercase()}", "app.${from.lowercase()}", id, null, 10_100, 0, 0,
        Notification.Builder(app, "a").setSmallIcon(Icon.createWithResource(app, R.drawable.ic_c)).setContentTitle(who).setContentText(text).setCategory(Notification.CATEGORY_MESSAGE).setWhen(at)
            .setContentIntent(PendingIntent.getActivity(app, id, Intent("open.$who"), PendingIntent.FLAG_IMMUTABLE)).apply {
                if (mine) setStyle(Notification.MessagingStyle(Person.Builder().setName("Me").build()).addMessage("Hi", at - 60_000, Person.Builder().setName(who).build()).addMessage("Ho", at, null as Person?))
                if (reply) addAction(Notification.Action.Builder(null, "Reply", null).addRemoteInput(RemoteInput.Builder("says").build()).build())
                if (group) addExtras(Bundle().apply { putBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, true) })
            }.build(),
        Process.myUserHandle(), minOf(at, Visit().now),
    )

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
    private fun before(who: String, right: List<Boolean>, off: Int = 0) = file.writeText((if (off > 0) file.readText() else "") + right.flatMapIndexed { i, it ->
        val at = NOON - (right.size - i) * 7_200_000L + off * 1_200_000L
        listOf("came\t$at\t$at\t0\t${Uri.encode("${owner("Messages")}|$who")}", "did\t${at + 120_000}\t${at + 150_000}\t60\t${Uri.encode("${owner("Messages")}|${if (it) who else "Kim"}")}")
    }.joinToString("") { "$it\n" })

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
    fun `whoever waits for an answer stands above the dock for an hour`() {
        begin()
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
        back(NOON + 40 * 60_000)
        rule.mainClock.advanceTimeBy(1500)
        settle()
        find("Robin, Messages").assertIsDisplayed()
        back(NOON + 61 * 60_000)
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
    fun `all who wait stand there side by side, the latest first, as far as there is room`() {
        val all = listOf("Robin", "Dad", "Somebody with a very long name")
        begin(says(all[2], at = NOON - 120_000))
        comes(says("Dad", at = NOON - 60_000))
        comes(says("Robin"))
        rule.mainClock.advanceTimeBy(1500)
        settle()
        shot("hints")
        val (robin, dad) = listOf("Robin", "Dad").map { find("$it, Messages").assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        assertTrue("$robin $dad", robin.right < dad.left && robin.top == dad.top)
        assertEquals(3, apps.certain(NOON).size)
        find("${all[2]}, Messages").assertIsNotDisplayed()
    }

    @Test
    fun `a code that has just come in is copied, and never written down`() {
        begin()
        comes(says("Bank", text = "Your code is 482 913. Never share it."))
        rule.mainClock.advanceTimeBy(1500)
        settle()
        shot("hint_code")
        find("Copy 482913, Messages").assertIsDisplayed()
        assertEquals("Copy 482913", names().first())
        assertFalse("${names()}", "Bank" in names())
        tap("Copy 482913, Messages")
        rest()
        val clip = app.getSystemService(ClipboardManager::class.java).primaryClip!!
        assertEquals("482913", "${clip.getItemAt(0).text}")
        assertTrue(clip.description.extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
        assertFalse("${names()}", names().any { "Copy" in it })
        assertEquals(0, opened().size)
        back(NOON + 60_000)
        assertFalse(file.readText(), "482" in file.readText())
        comes(says("Shop", text = "Your code is 7751", at = NOON + 60_000))
        back(NOON + 12 * 60_000)
        assertFalse("${names()}", names().any { "Copy" in it })
    }

    @Test
    fun `only a code is taken for one`() {
        for ((says, code) in listOf(
            "Your verification code is 123456" to "123456", "G-123456 is your Google verification code." to "123456", "481-205 is your WhatsApp code" to "481205", "Tu código es 5521." to "5521",
            "Ihr Code: 88120034" to "88120034", "您的验证码是 339201，5分钟内有效" to "339201", "PIN 0042" to "0042",
            "Use code 1234 for 20% off" to null, "Card ending 1234: code 987654" to null, "Your password was changed in 2026" to null, "See you at 1830" to null, "The code costs £12000" to null,
            "Decode 123456" to null, "Your code will come by post. Ring 08001234567" to null, "Your code is 12.3456" to null,
        )) assertEquals(says, code, Code.find(says))
    }

    @Test
    fun `whoever seldom gets an answer does not stand there, and a group has to earn it`() {
        before("Robin", List(4) { it == 0 })
        before("Dad", List(4) { it > 0 }, 1)
        before("Family", List(4) { it > 0 }, 2)
        before("Friends", List(5) { true }, 3)
        begin(says("Robin"))
        comes(says("Dad", at = NOON - 1000))
        for (it in listOf("Family", "Friends", "Neighbours")) comes(says(it, at = NOON - 2000, group = true))
        assertTrue("${names()}", names().containsAll(listOf("Robin", "Family", "Neighbours")))
        assertEquals(listOf("Dad", "Friends"), apps.certain(NOON).map(Errand::name))
    }

    @Test
    fun `whoever cannot be answered or is only a number does not wait for an answer`() {
        begin(says("Robin"))
        comes(says("Shop", reply = false))
        comes(says("+44 7700 900123"))
        assertEquals(listOf("Robin"), Notices.calls.map(Call::name))
    }

    @Test
    fun `somebody new has the odds of the others in the same app`() {
        before("Robin", List(8) { it == 0 })
        before("Dad", List(8) { it == 1 }, 1)
        begin(says("Shop"), says("Kim", from = "Phone"))
        assertEquals(listOf("Kim"), apps.certain(NOON).map(Errand::name))
    }

    @Test
    fun `it still knows who gets an answer after Android has ended it, and after an update`() {
        begin()
        // With an intelligent dock as well there is more to read first.
        done { apps.suggest(true) }
        File(app.filesDir, "habits").writeText((2000 downTo 1).joinToString("") { "${NOON - it * 60_000L}\t${NOON - it * 60_000L + 30_000}\t1\t60\tapp.${if (it % 3 == 0) "maps" else "phone"}/.Main0\n" })
        before("Robin", List(6) { it % 2 == 0 })
        val had = file.readLines().toSet()
        restart()
        rule.waitUntil(20_000) { settle(); apps.dock.isNotEmpty() }
        rest()
        assertTrue(file.readText(), file.readLines().containsAll(had))
        // While an app is brought up to date it is gone for a moment.
        gone = setOf(ComponentName("app.messages", "app.messages.Main"))
        shadowOf(app.getSystemService(LauncherApps::class.java)).notifyPackageAdded("app.messages")
        rule.waitUntil(20_000) { settle(); apps.all.none { it.name == "Messages" } }
        rest()
        assertTrue(file.readText(), file.readLines().containsAll(had))
    }

    @Test
    fun `whatever is held can be put away, until there is something new or for good`() {
        val now = Visit().now
        fun hold(what: String, then: String) {
            find("$what, Messages").performTouchInput { longClick() }
            settle()
            shot("pill held")
            rule.onNode(hasText(then)).performClick()
            rest()
            assertNull("nothing is opened", shadowOf(app).nextStartedActivity)
        }
        begin(says("Robin", at = now - 1_200_000), says("Dad", at = now - 1_800_000))
        hold("Robin", "Dismiss")
        find("Robin, Messages").assertDoesNotExist()
        find("Dad, Messages").assertIsDisplayed()
        assertFalse("nor in the list", "Robin" in names())
        comes(says("Robin", at = now - 600_000))
        find("Robin, Messages").assertIsDisplayed()

        hold("Robin", "Never show")
        find("Robin, Messages").assertDoesNotExist()
        rule.onNode(hasText("Undo")).performClick()
        rest()
        find("Robin, Messages").assertIsDisplayed()

        hold("Robin", "Never show")
        comes(says("Robin", at = now - 1000))
        find("Robin, Messages").assertDoesNotExist()
        restart()
        rule.waitUntil(20_000) { settle(); "Dad" in names() }
        rest()
        assertFalse("${names()}", "Robin" in names())
        // Switched on again, all may ask again.
        done { apps.plan(false) }
        done { apps.plan(true) }
        rest()
        assertTrue("${names()}", "Robin" in names())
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
        // Read in the app itself, which then takes it away.
        comes(says("Alex"))
        ears.onNotificationRemoved(says("Alex"), null, NotificationListenerService.REASON_APP_CANCEL)
        back(NOON + 90_000)
        assertTrue(file.readLines().any { it.startsWith("did") && "Alex" in it })
        // Swept away is not answered.
        comes(says("Kim"))
        ears.onNotificationRemoved(says("Kim"), null, NotificationListenerService.REASON_CANCEL)
        back(NOON + 120_000)
        assertFalse(file.readLines().any { it.startsWith("did") && "Kim" in it })
    }

    @Test
    fun `it is switched on and off in the settings`() {
        before("Robin", List(12) { true })
        begin(says("Robin"))
        rule.mainClock.advanceTimeBy(1500)
        settle()
        find("Robin, Messages").assertIsDisplayed()
        rule.onRoot().performTouchInput { longClick(Offset(centerX, height * .15f)) }
        settle()
        val switch = rule.onNode(hasText("Intelligent actions") and isToggleable())
        switch.performScrollTo().assertIsOn()
        shot("intelligent-actions")
        switch.performClick()
        rest()
        switch.assertIsOff()
        assertEquals(emptyList<String>(), names())
        assertFalse(apps.certain(NOON).any())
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
        // On the home screen it waits until it begins.
        find("Join Stand-up").assertDoesNotExist()
        list()
        shot("pills_join")
        tap("Join Stand-up")
        assertEquals("https://us02web.zoom.us/j/8412?pwd=a.1", opened().last().dataString)
        back(NOON + 7 * 60_000)
        // It has been joined already.
        find("Join Stand-up").assertDoesNotExist()
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, Meeting(NOON + 9 * 60_000))
        back(NOON + 8 * 60_000)
        rule.mainClock.advanceTimeBy(1500)
        settle()
        shot("hint_join")
        find("Join Stand-up").assertIsDisplayed()
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, Meeting(NOON + 40 * 60_000))
        back(NOON + 10 * 60_000)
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
