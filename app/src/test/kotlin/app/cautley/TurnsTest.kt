package app.cautley

import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/** What the digits do when an hour begins. */
@Config(qualifiers = "en-rGB-w360dp-h780dp-mdpi")
abstract class Hourly : Rig() {
    protected val visit: Visit get() = own("visit")

    protected fun pass(time: Int) = repeat(time / 16) {
        rule.mainClock.advanceTimeBy(16)
        ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
    }

    protected fun at(hour: Int, minute: Int) = NOON + ((hour - 10) * 60 + minute - 23) * 60_000
    protected fun says(hour: Int, minute: Int) = rule.runOnUiThread { visit.now = at(hour, minute) }

    /** Only the clock, and by hand from here on. */
    protected fun begin() {
        choices.events = false
        choices.alarm = false
        start()
        rule.mainClock.autoAdvance = false
        pass(2500)
    }

    /** All of the screen: on one line the digits are near the dock. */
    protected fun seen() = look().run { IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) } }
    /** How much there is above the dock. */
    protected fun ink() = clock().let { all -> all.count { it != all[0] } }
    protected fun assertSame(at: String, one: IntArray, other: IntArray) = differ(one, other).let { assertTrue("$at: $it", it < 60) }

    /** The clock at this time, with nothing going on. */
    protected fun rest(hour: Int, minute: Int): IntArray {
        choices.hourly = false
        says(hour, minute)
        pass(2500)
        return seen().also { choices.hourly = true }
    }

    /** From out of sight to where it belongs, and something in between, whatever it is set in. */
    protected fun every(hours: IntRange) {
        begin()
        val faces = Face.entries.filter { !it.round && it != Face.Words }
        for (hour in hours) {
            choices.face = faces[hour % faces.size]
            choices.type = Type.entries[hour % Type.entries.size]
            val name = "$hour, ${choices.face}, ${choices.type}"
            val rest = rest(24 + hour, 0)
            choices.hourly = false
            says(23 + hour, 59)
            pass(2500)
            choices.hourly = true
            says(24 + hour, 0)
            // All are gone by 592, and the first is back at 656. A busy machine can be a frame out.
            pass(608)
            if (choices.face == Face.Stacked) assertEquals("$name, before", 0, ink())
            val moved = (1..10).count { pass(224); differ(rest, seen()) > 60 }
            assertTrue("$name moved $moved times", moved > 4)
            pass(3500)
            assertSame("$name, after", rest, seen())
        }
    }
}

class MorningTest : Hourly() {
    @Test
    fun `every hour until noon begins out of sight and ends in its place`() = every(0..11)
}

class EveningTest : Hourly() {
    @Test
    fun `every hour from noon on begins out of sight and ends in its place`() = every(12..23)
}

class TurnsTest : Hourly() {
    private fun assertStill(what: String) {
        val rest = seen()
        repeat(8) {
            pass(304)
            assertSame(what, rest, seen())
        }
    }

    private fun assertPlays(what: String) {
        val one = seen()
        assertTrue(what, (1..8).any { pass(304); differ(one, seen()) > 60 })
    }

    @Test
    fun `a touch ends it`() {
        begin()
        val rest = rest(12, 0)
        says(11, 59)
        pass(2500)
        says(12, 0)
        pass(1900)
        assertTrue(differ(rest, seen()) > 60)
        // Any longer, and it opens the settings.
        rule.onRoot().performTouchInput { down(Offset(centerX, 60f)) }
        pass(384)
        rule.onRoot().performTouchInput { cancel() }
        pass(300)
        assertSame("after a touch", rest, seen())
        assertStill("after a touch")
    }

    @Test
    fun `it waits for whoever comes back, and only once`() {
        begin()
        says(10, 40)
        pass(2500)
        val app = rule.activityRule.scenario
        fun away(until: Long) {
            app.moveToState(Lifecycle.State.CREATED)
            SystemClock.setCurrentTimeMillis(until)
            app.moveToState(Lifecycle.State.RESUMED)
        }
        away(at(12, 17))
        pass(48)
        assertEquals(0, ink())
        assertPlays("back after noon")
        pass(6000)
        away(at(12, 41))
        pass(1500)
        assertStill("back again")
    }

    @Test
    fun `a new minute does not disturb it`() {
        begin()
        val rest = rest(12, 1)
        says(11, 59)
        pass(2500)
        says(12, 0)
        pass(2000)
        says(12, 1)
        pass(32)
        assertTrue(ink() > 1000)
        assertPlays("a minute later")
        pass(5000)
        assertSame("after it", rest, seen())
    }

    @Test
    fun `an hour that strikes during the last one's has its own`() {
        begin()
        says(10, 59)
        pass(2500)
        // Whoever comes just before noon.
        says(11, 59)
        pass(1000)
        says(12, 0)
        // The old ones sink. They do not vanish.
        pass(96)
        assertTrue(ink() > 1000)
        assertEquals(0, (1..60).minOf { pass(16); ink() })
        assertPlays("noon")
    }

    @Test
    fun `not in power saving mode, nor switched off, nor at first`() {
        app.getSharedPreferences("home", 0).edit().remove("hour").commit()
        begin()
        assertStill("at first")
        fun hour(hour: Int, what: String) {
            says(hour - 1, 59)
            pass(6000)
            says(hour, 0)
            // A figure that changes as it always does is there by then.
            pass(1900)
            assertStill(what)
        }
        choices.hourly = false
        hour(13, "switched off")
        choices.hourly = true
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(true)
        app.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        pass(48)
        assertTrue(Thrift.on)
        hour(16, "saving power")
    }

    @Test
    fun `whoever switches it on sees it`() {
        choices.hourly = false
        start()
        rule.onRoot().performTouchInput { longClick(Offset(centerX, height * .15f)) }
        settle()
        rule.mainClock.autoAdvance = false
        pass(1000)
        assertStill("before")
        rule.onNode(hasText("Hourly animation")).performScrollTo().performClick()
        pass(1500)
        assertTrue(choices.hourly)
        shot("switched")
        assertPlays("switched on")
        pass(5000)
        assertStill("after")
    }
}
