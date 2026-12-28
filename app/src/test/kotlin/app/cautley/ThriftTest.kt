package app.cautley

import android.app.usage.UsageStatsManager
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.media.session.PlaybackState
import android.net.Uri
import android.os.PowerManager
import android.provider.CalendarContract
import android.view.ViewTreeObserver
import androidx.compose.runtime.MutableState
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.ShadowUsageStatsManager.UsageStatsBuilder
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.File
import java.time.Duration
import java.util.concurrent.TimeUnit

/** What the launcher does without while the phone saves its battery. */
@Config(qualifiers = "en-rGB-w360dp-h780dp-mdpi")
class ThriftTest : Rig() {
    private fun save(on: Boolean) {
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(on)
        app.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        settle()
        assertEquals(on, Thrift.on)
    }

    /** How often the screen is drawn in so many seconds, with nobody touching it. */
    private fun frames(seconds: Int): Int {
        var stale = false
        var drawn = 0
        val watch = ViewTreeObserver.OnPreDrawListener { stale = true; true }
        val seen = rule.activity.window.decorView.viewTreeObserver
        look()
        rule.runOnUiThread { seen.addOnPreDrawListener(watch) }
        repeat(seconds * 1000 / 16) {
            rule.mainClock.advanceTimeBy(16)
            ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
            if (!stale) return@repeat
            // Here nothing is drawn, and so nothing new asked for, until somebody looks.
            look()
            drawn++
            stale = false
        }
        rule.runOnUiThread { seen.removeOnPreDrawListener(watch) }
        return drawn
    }

    private fun assertFrames(many: IntRange, of: Int) = assertTrue("$of frames, not $many", of in many)

    @Test
    fun `seconds no longer glide, and those nobody reads come five at a time`() {
        start()
        choices.seconds = Seconds.Shadow
        rule.mainClock.autoAdvance = false
        frames(2)
        assertFrames(20..200, frames(3))
        save(true)
        frames(2)
        assertFrames(1..4, frames(10))
        choices.seconds = Seconds.Tape
        frames(2)
        assertFrames(4..8, frames(5))
    }

    @Test
    fun `a new minute is simply there`() {
        start()
        rule.mainClock.autoAdvance = false
        val visit = own<Visit>("visit")
        fun minute(): Int {
            frames(2)
            rule.runOnUiThread { visit.now += 60_000 }
            return frames(3)
        }
        assertFrames(20..200, minute())
        save(true)
        assertFrames(1..3, minute())
    }

    @Test
    fun `a held icon comes to rest`() {
        start()
        save(true)
        rule.mainClock.autoAdvance = false
        find("Browser").performTouchInput { down(center) }
        frames(3)
        assertFrames(0..0, frames(2))
    }

    @Test
    fun `what is playing no longer ripples, nor under the notification panel`() {
        start()
        val music = own<Music>("music")
        fun set(name: String, to: Any) = ReflectionHelpers.getField<MutableState<Any>>(music, "$name\$delegate").run { value = to }
        rule.runOnUiThread {
            set("allowed", true)
            set("live", true)
            set("state", PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f).build())
        }
        settle()
        rule.mainClock.autoAdvance = false
        frames(3)
        assertFrames(30..200, frames(2))
        fun covered(it: Boolean) = rule.runOnUiThread {
            ReflectionHelpers.callInstanceMethod<Unit>(rule.activity.window.decorView.viewTreeObserver, "dispatchOnWindowFocusChange", ClassParameter.from(Boolean::class.java, !it))
        }
        covered(true)
        frames(2)
        assertFrames(0..0, frames(2))
        covered(false)
        assertFrames(30..200, frames(2))
        save(true)
        frames(2)
        assertFrames(2..5, frames(4))
    }

    @Test
    fun `a new photo is only looked into once there is power, or somebody wants to know`() {
        start()
        save(true)
        choices.behind = true
        val photo = File(app.cacheDir, "photo.jpg")
        fun pick(wall: Wall) {
            photo.outputStream().use { wall.paint(app, false, 360, 780).compress(Bitmap.CompressFormat.JPEG, 90, it) }
            done { pictures.choose(Uri.fromFile(photo), false, 360, 780) }
            repeat(5) { settle(); Thread.sleep(100) }
            assertNull(pictures.day!!.near)
        }
        fun found() = rule.waitUntil(120_000) { settle(); pictures.day?.near != null }
        pick(Wall.Horse)
        save(false)
        found()
        // What was found out once costs nothing.
        save(true)
        restart()
        rule.waitUntil(20_000) { settle(); pictures.day != null }
        found()
        pick(Wall.Dune)
        edit()
        found()
    }

    private fun leave() = rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
    private fun back() = rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
    private fun rest() = repeat(5) { settle(); Thread.sleep(50) }

    @Test
    fun `the calendar is only asked when it has changed, and now and then`() {
        start()
        fun shows(title: String) = rule.waitUntil(20_000) { settle(); rule.onAllNodes(hasText(title, true)).fetchSemanticsNodes().isNotEmpty() }
        shows("Lunch with Alex")
        rest()
        val visit = own<Visit>("visit")
        val before = asked
        for (covered in listOf(true, false)) {
            rule.runOnUiThread { visit.covered = covered }
            rest()
        }
        leave()
        back()
        rest()
        rule.runOnUiThread { visit.now += 60_000 }
        rest()
        assertEquals(before, asked)
        lunch = "Lunch with Kim"
        app.contentResolver.notifyChange(CalendarContract.CONTENT_URI, null)
        shows("Lunch with Kim")
        assertEquals(before + 1, asked)
        rule.runOnUiThread { visit.now += 15 * 60_000 }
        rest()
        assertEquals(before + 2, asked)
    }

    @Test
    fun `out of sight, a night of updates is one change`() {
        start()
        val apps = own<Apps>("apps")
        fun comes(name: String) {
            install(name, 0)
            shadowOf(app.getSystemService(LauncherApps::class.java)).notifyPackageAdded("app.${name.lowercase()}")
            rest()
        }
        fun knows(name: String) = apps.named.any { it.name == name }
        comes("Notes")
        assertTrue(knows("Notes"))
        leave()
        comes("Clock")
        ShadowLooper.idleMainLooper(40, TimeUnit.SECONDS)
        comes("Files")
        ShadowLooper.idleMainLooper(40, TimeUnit.SECONDS)
        rest()
        assertFalse(knows("Clock"))
        ShadowLooper.idleMainLooper(30, TimeUnit.SECONDS)
        rest()
        assertTrue(knows("Clock") && knows("Files"))
        comes("Mail")
        assertFalse(knows("Mail"))
        back()
        rest()
        assertTrue(knows("Mail"))
    }

    @Test
    fun `what is used most is asked for once an hour`() {
        start()
        val stats = shadowOf(app.getSystemService(UsageStatsManager::class.java))
        fun used(name: String, much: Long) {
            stats.addUsageStats(
                UsageStatsManager.INTERVAL_BEST,
                UsageStatsBuilder.newBuilder().setPackageName(name).setFirstTimeStamp(NOON - 1000).setLastTimeStamp(NOON).setTotalTimeInForeground(much).build(),
            )
            leave()
            back()
            rest()
        }
        fun first() = own<Apps>("apps").used.first().name
        used("app.maps", 1000)
        assertEquals("Maps", first())
        used("app.camera", 2000)
        assertEquals("Maps", first())
        ShadowSystemClock.advanceBy(Duration.ofMinutes(61))
        used("app.camera", 1000)
        assertEquals("Camera", first())
    }
}
