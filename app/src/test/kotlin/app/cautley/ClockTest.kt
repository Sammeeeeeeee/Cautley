package app.cautley

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.os.Process
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.TimeUnit

/** What becomes of a new minute while something else is in the way of the clock. */
@Config(qualifiers = "en-rGB-w360dp-h780dp-mdpi")
class ClockTest : Rig() {
    private val visit: Visit get() = own("visit")
    private val home = SemanticsMatcher("home") { node -> node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label == "App list" } }

    private fun pass(time: Int) = repeat(time / 16) {
        rule.mainClock.advanceTimeBy(16)
        ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
    }

    private fun says(hour: Int, minute: Int) = rule.runOnUiThread { visit.now = NOON + ((hour - 10) * 60 + minute - 23) * 60_000 }
    private fun pixels() = look().run { IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) } }

    @OptIn(ExperimentalTestApi::class)
    private fun list() = rule.onNode(home).performCustomAccessibilityActionWithLabel("App list")
    private fun back() = rule.runOnUiThread { visit.calls++ }

    /** Only the cursor of the search field may be another, which blinks. */
    private fun assertSame(at: String, one: IntArray, other: IntArray) = differ(one, other).let { assertTrue("$at: $it", it < 100) }

    /** Only the clock, and by hand from here on. */
    private fun begin() {
        choices.events = false
        choices.alarm = false
        start()
        rule.mainClock.autoAdvance = false
        says(10, 29)
        pass(2500)
    }

    @Test
    fun `nothing of it sinks through the list`() {
        begin()
        list()
        pass(2000)
        val still = pixels()
        fun look(at: String) = repeat(40) {
            pass(48)
            assertSame("$at, ${it * 48} ms", still, pixels())
        }
        says(10, 30)
        look("a new minute")
        says(23, 59)
        look("evening")
        says(24, 0)
        look("midnight")
        /** The list as it opens, after a minute that has only just begun, or not. */
        fun opening(minute: Int): List<IntArray> {
            back()
            pass(2500)
            says(24, minute)
            pass(96)
            list()
            pass(700)
            return List(20) { pass(48); pixels() }
        }
        opening(0).zip(opening(1)).forEachIndexed { i, (one, other) -> assertSame("a minute from just before, ${i * 48} ms", one, other) }
    }

    /** The sun stands lower than any digit, and in summer until late. */
    @Test
    fun `nor does any of it stay there`() {
        begin()
        list()
        pass(2000)
        fun top() = look().run { IntArray(width * 60).also { getPixels(it, 0, width, 0, 0, width, 60) } }
        for (face in Face.entries) for (seconds in listOf(Seconds.None, Seconds.Full, Seconds.Shadow)) {
            choices.face = face
            choices.seconds = seconds
            for (hour in listOf(6, 13, 20)) {
                says(hour, 0)
                pass(1500)
                assertEquals("$face, $seconds, $hour:00", 1, top().toSet().size)
            }
        }
    }

    @Test
    fun `whoever comes back finds the right time`() {
        begin()
        /** The way home after a minute that came while [away], or before. */
        fun film(minute: Int, away: () -> Unit, home: () -> Unit): List<IntArray> {
            says(10, 30 + minute)
            pass(2500)
            away()
            says(10, 30)
            pass(48)
            home()
            return List(60) { pass(16); pixels() }
        }
        /** One may set off a frame or two after the other. */
        fun same(away: () -> Unit, home: () -> Unit) {
            val (usual, new) = listOf(0, -1).map { film(it, away, home) }
            new.forEachIndexed { i, one -> assertTrue("${i * 16} ms", usual.subList(maxOf(0, i - 2), minOf(60, i + 3)).any { differ(it, one) < 100 }) }
        }
        same({ list(); pass(2000) }, ::back)
        val app = rule.activityRule.scenario
        same({ app.moveToState(Lifecycle.State.CREATED); SystemClock.setCurrentTimeMillis(NOON + 7 * 60_000) }, { app.moveToState(Lifecycle.State.RESUMED) })
    }

    @Test
    fun `beside a tall widget no figure turns into the next in plain sight`() {
        val widgets = own<Widgets>("widgets")
        val shadow = shadowOf(app.getSystemService(AppWidgetManager::class.java))
        val kind = ComponentName("app.maps", "app.maps.Weather")
        shadow.addInstalledProvider(AppWidgetProviderInfo().apply {
            provider = kind
            widgetCategory = AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN
            ReflectionHelpers.setField(this, "providerInfo", ActivityInfo().apply { applicationInfo = ApplicationInfo().apply { uid = Process.myUid() } })
        })
        start()
        rule.runOnUiThread { widgets.bring("${kind.flattenToString()} 330") }
        settle()
        val asked = shadowOf(rule.activity).nextStartedActivityForResult.intent
        shadow.bindAppWidgetId(asked.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1), kind)
        rule.runOnUiThread { shadowOf(rule.activity).receiveResult(asked, Activity.RESULT_OK, null) }
        settle()
        begin()
        says(11, 59)
        pass(2500)
        /** How much there is to see of the second figure of the hour. */
        fun second() = look().run { (0 until height / 4).sumOf { y -> (width / 2 until width).count { x -> getPixel(x, y).let { Color.blue(it) - Color.red(it) > 100 } } } }
        assertTrue(second() > 1000)
        says(12, 0)
        assertEquals(0, (1..60).minOf { pass(16); second() })
        pass(2000)
        assertTrue(second() > 1000)
    }
}
