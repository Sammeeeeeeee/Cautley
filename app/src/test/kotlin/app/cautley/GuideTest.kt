package app.cautley

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A phone nobody has used the launcher on yet. */
class GuideTest : Rig() {
    override fun prepare() {
        app.getSharedPreferences("home", 0).edit().clear().commit()
    }

    private fun says(text: String) {
        rule.mainClock.advanceTimeBy(1500)
        settle()
        rule.onNode(hasText(text)).assertIsDisplayed()
        shot(text)
    }
    private fun gone(text: String) = rule.onNode(hasText(text)).assertDoesNotExist()
    private fun touch(how: TouchInjectionScope.() -> Unit) {
        rule.onRoot().performTouchInput(how)
        settle()
    }
    private fun TouchInjectionScope.at(x: Float, y: Float) = Offset(width * x, height * y)
    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }
    private fun press(text: String) {
        rule.onNode(hasText(text) and hasClickAction()).run { if (text !in listOf("Skip guide", "Start guide") || choices.guided) performScrollTo() else this }.performClick()
        settle()
    }

    @Test
    fun `each gesture leads to the next, and the last one to Settings`() {
        start()
        press("Start guide")
        says("Swipe up to search")
        touch { swipe(at(.5f, .7f), at(.5f, .3f), 200) }
        says("Swipe down to go home")
        touch { swipe(at(.5f, .2f), at(.5f, .6f), 200) }
        says("Swipe down the edge for A to Z")
        touch { swipe(at(.97f, .3f), at(.97f, .5f), 400) }
        says("Tap an empty space to go home")
        touch { down(at(.5f, .06f)); up() }
        says("Swipe the dock for widgets")
        touch { swipe(at(.7f, .925f), at(.3f, .925f), 200) }
        rule.activityRule.scenario.recreate()
        start()
        says("Hold an app for options")
        find("Browser").performTouchInput { longClick() }
        // What the app offers is looked up before its menu opens.
        rule.waitUntil(20_000) { settle(); rule.onAllNodes(hasText("Uninstall")).fetchSemanticsNodes().isNotEmpty() }
        shot("menu")
        back()
        says("Hold the clock to edit")
        edit()
        shot("editor")
        back()
        says("Hold an empty space for Settings")
        assertFalse(choices.guided)
        touch { longClick(at(.5f, .15f)) }
        says("Settings")
        assertTrue(choices.guided)
        back()
        gone("Skip guide")

        touch { longClick(at(.5f, .15f)) }
        press("Gestures")
        shot("Gestures")
        press("Start guide")
        says("Swipe up to search")
    }

    @Test
    fun `it can be skipped, and does not come back`() {
        start()
        press("Start guide")
        press("Skip guide")
        gone("Swipe up to search")
        rule.activityRule.scenario.recreate()
        start()
        gone("Swipe up to search")
    }

    @Test
    fun `whoever has used the launcher before does not see it`() {
        val kept = app.getSharedPreferences("home", 0)
        kept.edit().clear().commit()
        assertFalse(Choices(app).guided)
        kept.edit().clear().putInt("keyboard", 700).commit()
        assertTrue(Choices(app).guided)
    }
}
