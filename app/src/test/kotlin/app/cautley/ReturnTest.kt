package app.cautley

import android.content.Intent
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.TimeUnit

/** However the home screen comes back, the dock ends up as wide as it was, and where it was. */
class ReturnTest : Rig() {
    private val visit: Visit get() = own("visit")
    private val home = SemanticsMatcher("home") { node -> node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label == "App list" } }

    private fun pass(time: Int) = repeat(time / 16) {
        rule.mainClock.advanceTimeBy(16)
        ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
    }

    /** From the first icon in the dock to the chevron. */
    private fun dock() = listOf("Browser", "Widgets").map { find(it).fetchSemanticsNode().boundsInRoot.center.x }

    private fun begin(): List<Float> {
        start()
        rule.mainClock.autoAdvance = false
        pass(2000)
        return dock()
    }

    /** Out of view nothing is drawn, so what happens there and on the way back is only seen by the next frame. */
    private fun back(call: Boolean) = rule.runOnUiThread {
        visit.leavings++
        visit.since = SystemClock.uptimeMillis()
        visit.arrivals++
        if (!call) return@runOnUiThread
        visit.called = visit.since
        visit.calls++
    }

    @Test
    fun `something in front leaves it as it is`() {
        val rest = begin()
        rule.runOnUiThread { visit.covered = true }
        pass(1000)
        assertEquals(rest, dock())
    }

    @Test
    fun `an app that opened a moment ago`() {
        val rest = begin()
        find("Browser").performClick()
        pass(200)
        back(call = false)
        pass(2000)
        assertEquals(rest, dock())
    }

    /** Android watches the finger too. Once it knows the home gesture it takes the finger away, and asks for home when that lifts. */
    @Test
    fun `a swipe up from the very bottom brings up search, however late Android takes it over`() {
        begin()
        for (steps in 0..6) {
            rule.onRoot().performTouchInput {
                down(Offset(centerX, height - 20f))
                repeat(steps) { moveBy(Offset(0f, -60f), 16) }
                cancel()
            }
            pass(48)
            rule.runOnUiThread { home() }
            pass(1500)
            rule.onNode(home).assertDoesNotExist()
            rule.runOnUiThread { home() }
            pass(1500)
            rule.onNode(home).assertExists()
        }
    }

    private fun home() = ReflectionHelpers.callInstanceMethod<Unit>(rule.activity, "onNewIntent", ReflectionHelpers.ClassParameter.from(Intent::class.java, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)))

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `an app that was opened from the list`() {
        val rest = begin()
        rule.onNode(home).performCustomAccessibilityActionWithLabel("App list")
        pass(1500)
        rule.runOnUiThread { visit.kept = true }
        back(call = true)
        pass(2000)
        assertEquals(rest, dock())
    }
}
