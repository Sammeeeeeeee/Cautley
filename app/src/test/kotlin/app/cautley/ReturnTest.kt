package app.cautley

import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.shadows.ShadowLooper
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
