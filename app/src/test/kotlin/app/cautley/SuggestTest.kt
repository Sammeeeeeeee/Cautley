package app.cautley

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowUsageStatsManager.EventBuilder
import java.io.File

/** The dock has what is likely to be opened next, if that is wanted. It is Thursday, 25 June 2026, 8:00: a test cannot turn the clock back from Sunday. */
class SuggestTest : Rig() {
    private val apps: Apps get() = own("apps")
    private val file get() = File(app.filesDir, "habits")
    private fun written(name: String) = file.takeIf(File::exists)?.readLines().orEmpty().count { "app.${name.lowercase()}/" in it }
    private fun dock() = apps.dock.map(App::name)

    override fun prepare() {
        SystemClock.setCurrentTimeMillis(NOW)
        for (name in listOf("Radio", "Notes")) install(name, 0xFF00838F.toInt())
        install("Desk", 0, filter = IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) })
        // Before today another home screen was in use. Maps was opened from it at 8, and something else at any time.
        for (day in 1..3) {
            open(NOW - day * DAY, "maps")
            for (hour in 2..12) listOf("phone", "messages", "browser", "camera").forEachIndexed { i, name -> open(NOW - day * DAY + hour * HOUR + i * 600_000, name) }
        }
        // Radio only ever comes out of another app, which is worth knowing. But from here nobody opens it.
        for (day in 1..3) event(NOW - day * DAY + 1000, "app.radio")
    }

    private fun event(at: Long, name: String, what: Int = UsageEvents.Event.ACTIVITY_RESUMED) = shadowOf(app.getSystemService(UsageStatsManager::class.java))
        .addEvent(EventBuilder.buildEvent().setTimeStamp(at).setPackage(name).setEventType(what).build())
    private fun open(at: Long, name: String) {
        event(at - 1000, "app.desk")
        event(at, "app.$name")
    }

    private fun begin() {
        start()
        rule.waitUntil(20_000) { settle(); apps.dock.isNotEmpty() }
    }

    private fun suggest(on: Boolean) {
        done { apps.suggest(on) }
        settle()
    }

    /** Goes away, and comes back at some other time. */
    private fun back(at: Long) {
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        SystemClock.setCurrentTimeMillis(at)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rest()
    }

    private fun tapped(name: String) {
        rule.runOnUiThread { apps.all.first { it.name == name }.let { apps.open(it, android.graphics.Rect(), null) } }
        rest()
    }

    @Test
    fun `it knows the last few days at once, and the dock follows the time only while nobody looks`() {
        begin()
        assertFalse(file.exists())
        suggest(true)
        assertTrue("${dock()}", "Maps" in dock())
        shot("suggested")
        assertEquals(3, written("maps"))
        assertEquals(3, written("radio"))
        assertFalse("Radio" in dock())
        SystemClock.setCurrentTimeMillis(NOW + 7 * HOUR)
        done { apps.refresh() }
        assertTrue("Maps" in dock())
        back(NOW + 7 * HOUR)
        assertFalse("${dock()}", "Maps" in dock())
        back(NOW + DAY)
        assertTrue("${dock()}", "Maps" in dock())
        back(NOW + 2 * DAY)
        assertFalse("${dock()}", "Maps" in dock())
    }

    @Test
    fun `the list begins with the dock, then whatever just missed it, and stays so while it is open`() {
        begin()
        suggest(true)
        val rest = apps.all.filter { it !in apps.dock }.map(App::name)
        // Of what is left, only one was ever opened from a home screen.
        val next = apps.next.map(App::name)
        assertEquals("${dock()} $next", 1, next.size)
        assertTrue("$rest $next", next[0] in rest && next[0] !in dock())
        rule.onRoot().performTouchInput { swipeUp(height * .6f, height * .1f, 200) }
        rule.mainClock.advanceTimeBy(2000)
        settle()
        shot("next")
        fun top(name: String) = rule.onNode(hasText(name)).fetchSemanticsNode().boundsInRoot.top
        assertTrue(rest.filter { it != next[0] }.all { top(it) > top(next[0]) })
        assertEquals(TOP, dock().size)
        assertTrue(dock().all { find(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top < top(next[0]) })
        val before = apps.next
        SystemClock.setCurrentTimeMillis(NOW + 7 * HOUR)
        done { apps.refresh() }
        assertEquals(before, apps.next)
        suggest(false)
        assertEquals(emptyList<App>(), apps.next)
    }

    @Test
    fun `what it goes by can be looked into, but not who people are, nor what is hidden`() {
        fun person(name: String) = Uri.encode("${Notices.owner("app.messages", Process.myUserHandle())}|$name")
        File(app.filesDir, "errands").writeText("did\t${NOW - HOUR}\t${NOW - HOUR}\t60\t${person("Robin")}\ncame\t${NOW - DAY}\t${NOW - DAY}\t60\t${person("Dad")}\ncame\t${NOW - HOUR}\t${NOW - HOUR}\t60\t${person("Robin")}\n")
        begin()
        suggest(true)
        done { apps.hide(apps.all.first { it.name == "Radio" }, true) }
        val before = apps.dock.map(App::id)
        tapped(apps.dock[1].name)
        back(NOW + 60_000)
        val said = done { apps.report() }.lines().map { it.split('\t') }.groupBy({ it[0] }) { it.drop(1) }
        assertEquals(listOf(before[1], "2", before.joinToString(" ")), said["shown"]!!.single().drop(1))
        assertEquals(listOf("other|0", "other|1", "other|0").map { it.replace("other", Notices.owner("app.messages", Process.myUserHandle())) }, (said["did"]!! + said["came"]!!).map { it.last() })
        assertTrue("${said["used"]}", said["used"]!!.any { "app.maps/" in it.last() })
        assertTrue("${said["event"]}", listOf("app.desk", "app.maps", "other").all { name -> said["event"]!!.any { it.last() == name } })
        val all = said.values.flatten().flatten().joinToString()
        for (it in listOf("Robin", "Dad", "radio")) assertFalse(it, all.contains(it, true))
    }

    @Test
    fun `off, it writes nothing down and forgets nothing`() {
        begin()
        suggest(true)
        tapped("Notes")
        back(NOW + 60_000)
        assertEquals(1, written("notes"))
        suggest(false)
        tapped("Notes")
        open(NOW + 70_000, "maps")
        event(NOW + 90_000, "app.desk")
        back(NOW + 120_000)
        assertEquals(1, written("notes"))
        assertEquals(3, written("maps"))
        suggest(true)
        assertTrue("Maps" in dock())
        restart()
        rule.waitUntil(20_000) { settle(); apps.dock.isNotEmpty() }
        assertTrue("Maps" in dock())
        back(NOW + 180_000)
        assertEquals(1, written("notes"))
        assertEquals(3, written("maps"))
    }

    @Test
    fun `on and straight off again is off`() {
        begin()
        val before = dock()
        done {
            coroutineScope {
                launch(start = CoroutineStart.UNDISPATCHED) { apps.suggest(true) }
                apps.suggest(false)
            }
        }
        assertEquals(before, dock())
        // While it was on it may just have had the time to write down what Android remembers. Nothing comes after that.
        val had = file.readText()
        tapped("Notes")
        back(NOW + 60_000)
        assertEquals(had, file.readText())
        assertEquals(0, written("notes"))
    }

    @Test
    fun `a look turns it on and off as well`() {
        begin()
        val before = dock()
        done { app.cautley.looks.save(null) }
        suggest(true)
        val after = dock()
        assertTrue("Maps" in after)
        done { app.cautley.looks.save(null) }
        val (off, on) = app.cautley.looks.all
        done { app.cautley.looks.wear(off) }
        rule.waitUntil(20_000) { settle(); dock() == before }
        val written = file.readText()
        tapped("Notes")
        back(NOW + 60_000)
        assertEquals("nothing more is written down", written, file.readText())
        done { app.cautley.looks.wear(on) }
        rule.waitUntil(20_000) { settle(); "Maps" in dock() }
        tapped("Notes")
        back(NOW + 120_000)
        assertEquals("only what was opened since", 1, written("notes"))
    }

    @Test
    fun `on a new phone it also remembers apps that are still to come`() {
        file.writeText("${NOW - DAY}\t${NOW - DAY + 1000}\t1\t60\tapp.later/.Main0\n")
        begin()
        suggest(true)
        back(NOW + 60_000)
        assertEquals(1, written("later"))
        assertFalse("Later" in dock())
    }

    @Test
    fun `what is hidden is forgotten and not suggested`() {
        begin()
        suggest(true)
        done { apps.hide(apps.all.first { it.name == "Maps" }, true) }
        rest()
        assertFalse("Maps" in dock())
        assertEquals(0, written("maps"))
        tapped("Phone")
        back(NOW + DAY)
        assertFalse("Maps" in dock())
    }

    @Test
    fun `it goes by what Android has seen`() {
        for ((at, name) in listOf(0 to "desk", 5 to "maps", 65 to "notes", 90 to "desk", 91 to "camera", 91 to "browser", 120 to "", 300 to "browser", 310 to "desk", 400 to "phone")) {
            if (name.isEmpty()) event(NOW + at * 1000, "android", UsageEvents.Event.SCREEN_NON_INTERACTIVE) else event(NOW + at * 1000, "app.$name")
        }
        fun seen(came: Long) = app.getSystemService(UsageStatsManager::class.java).queryEvents(NOW, NOW + HOUR).moments(setOf("app.desk"), listOf("maps", "notes", "camera", "browser", "phone").associate { "app.$it" to it }, "app.desk", false, came)
            .map { "${it.id} from ${(it.at - NOW) / 1000} to ${(it.until - NOW) / 1000}${if (it.home) " home" else ""}" }
        val over = listOf("maps from 0 to 65 home", "notes from 65 to 90", "browser from 90 to 120 home", "browser from 300 to 310")
        assertEquals("the last one may still be in use", over, seen(NOW + 305_000))
        assertEquals("until the home screen is back", over + "phone from 310 to 500 home", seen(NOW + 500_000))
    }

    @Test
    fun `another home screen only counts until this one was there`() {
        for ((at, name) in listOf(0 to "other", 5 to "maps", 20 to "desk", 25 to "notes", 40 to "other", 41 to "camera", 60 to "other", 61 to "desk", 65 to "phone", 80 to "desk")) event(NOW + at * 1000, "app.$name")
        fun opened(before: Boolean) = app.getSystemService(UsageStatsManager::class.java).queryEvents(NOW, NOW + HOUR).moments(setOf("app.desk", "app.other"), listOf("maps", "notes", "camera", "phone").associate { "app.$it" to it }, "app.desk", before)
            .also { assertEquals(4, it.size) }.filter(Moment::home).map(Moment::id)
        assertEquals(listOf("maps", "notes", "phone"), opened(false))
        assertEquals(listOf("notes", "phone"), opened(true))
    }

    @Test
    fun `what was opened from elsewhere counts on the very next return`() {
        begin()
        suggest(true)
        // Out of a notification, and Android does not say yet that the home screen is back.
        event(NOW + 60_000, "app.notes")
        back(NOW + 120_000)
        assertEquals(1, written("notes"))
        // By now it does, and that it was back a moment before it said so here.
        event(NOW + 119_960, app.packageName)
        event(NOW + 130_000, "app.camera")
        back(NOW + 180_000)
        assertEquals(1, written("notes"))
        assertTrue("it was opened from the home screen", file.readLines().last().run { "\t1\t" in this && "app.camera" in this })
        // The one the phone came with only shows what is open.
        event(NOW + 179_960, app.packageName)
        event(NOW + 181_000, "app.maps")
        event(NOW + 190_000, "app.desk")
        event(NOW + 192_000, "app.radio")
        back(NOW + 240_000)
        assertEquals(listOf("app.maps 1", "app.radio 0"), file.readLines().takeLast(2).map { it.split('\t').run { "${last().substringBefore('/')} ${get(2)}" } })
    }

    @Test
    fun `what an older version has mixed up is made again, as far as Android remembers`() {
        val old = listOf(-9 * DAY to "maps", -2 * DAY + 5 * HOUR to "maps", -2 * DAY + 6 * HOUR to "later").joinToString("") { (at, name) -> "${NOW + at}\t${NOW + at + 1000}\t1\t60\tapp.$name/.Main0\n" }
        file.writeText(old)
        begin()
        suggest(true)
        val now = file.readLines()
        assertTrue("$now", old.lines()[0] in now && old.lines()[1] !in now && old.lines()[2] in now)
        assertEquals(4, written("maps"))
        back(NOW + 60_000)
        assertEquals("only once", now, file.readLines())
        assertTrue("it learns from that at once", File(app.filesDir, "hunch.own").exists())
    }

    @Test
    fun `it knows what was just open even if Android is late`() = runBlocking {
        val habits = Habits(app)
        val before = List(25) { Moment("app.maps/.Main0", NOW - DAY + it * 60_000, NOW - DAY + it * 60_000 + 30_000) }
        habits.wake()
        habits.arrive()
        habits.add("app.notes/.Main0", emptyList(), emptyList())
        SystemClock.setCurrentTimeMillis(NOW + 40_000)
        habits.arrive()
        habits.learn { before }
        assertEquals(0, written("notes"))
        assertTrue("app.notes/.Main0" in habits.suggest(emptySet()))
        habits.learn { listOf(Moment("app.notes/.Main0", NOW, NOW + 40_010)) }
        habits.learn { emptyList() }
        assertEquals(1, written("notes"))
    }

    @Test
    fun `favourites keep their places`() {
        begin()
        done { apps.favourite(apps.all.first { it.name == "Notes" }) }
        val place = dock().indexOf("Notes")
        suggest(true)
        for (at in listOf(NOW + 7 * HOUR, NOW + DAY, NOW + 2 * DAY)) {
            back(at)
            assertEquals(place, dock().indexOf("Notes"))
        }
    }

    @Test
    fun `the switch says when favourites leave no room`() {
        begin()
        done { for (name in listOf("Phone", "Messages", "Browser", "Camera")) if (apps.all.first { it.name == name }.id !in choices.favourites) apps.favourite(apps.all.first { it.name == name }) }
        rule.onRoot().performTouchInput { longClick(Offset(centerX, height * .15f)) }
        settle()
        val switch = rule.onNode(hasText("Intelligent dock") and isToggleable())
        switch.assertIsOff()
        rule.mainClock.autoAdvance = false
        switch.performScrollTo().performClick()
        rule.mainClock.advanceTimeBy(1000)
        switch.assertIsOn()
        rule.onNode(hasText("Your favourites fill the dock")).assertIsDisplayed()
        shot("suggested-full")
        rule.mainClock.autoAdvance = true
        settle()
        assertEquals(setOf("Phone", "Messages", "Browser", "Camera"), dock().toSet())
    }

    private companion object {
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
        const val NOW = NOON + 4 * DAY - 2 * HOUR - 1_418_000
    }
}
