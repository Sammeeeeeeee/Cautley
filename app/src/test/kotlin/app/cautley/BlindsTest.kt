package app.cautley

import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.os.Build
import android.os.Process
import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers

/** Samsung's Privacy display is on for as long as the launcher shows something hidden or locked, and no longer. */
@Config(sdk = [37], shadows = [BlindsTest.Galaxy::class])
class BlindsTest : Rig() {
    @Implements(Blinds::class)
    class Galaxy {
        @Implementation
        fun getThere() = there

        @Implementation
        fun shut(view: View, size: IntSize) {
            shut = size.width > 0
        }

        @Implementation
        fun open(view: View) {
            shut = false
        }
    }

    override fun prepare() {
        // There is only one, and an earlier test may have made it without its shadow.
        ReflectionHelpers.setField(Blinds, "__robo_data__", Galaxy())
        there = true
        shut = false
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT_FULL", Build.VERSION_CODES_FULL.CINNAMON_BUN_2)
    }

    private fun lock(name: String) {
        val info = ApplicationInfo().apply { packageName = name; isAppLockSupported = true; isAppLockEnabled = true }
        shadowOf(app.getSystemService(LauncherApps::class.java)).addApplicationInfo(Process.myUserHandle(), name, info)
    }

    /** Waits until the launcher has heard from Android what is locked. It asks in the background. */
    private fun known() = rule.waitUntil(20_000) { settle(); own<Apps>("apps").locks.isNotEmpty() }

    private fun leave() = rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)

    private fun comeBack() {
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        settle()
    }

    private fun settings() {
        rule.onRoot().performTouchInput { longClick(Offset(centerX, height * .15f)) }
        settle()
    }

    private fun press(text: String) {
        rule.onNode(hasText(text) and hasClickAction()).performScrollTo().performClick()
        settle()
    }

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    @Test
    fun `it is on while a locked app is in the dock`() {
        lock("app.browser")
        start()
        known()
        assertTrue(own<Apps>("apps").dock.any { it.name == "Browser" })
        assertFalse("not before it is asked for", shut)
        choices.blinds = true
        settle()
        assertTrue(shut)
        leave()
        assertFalse("never in an app", shut)
        comeBack()
        assertTrue(shut)
        settings()
        assertFalse("no app to open here", shut)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `or in the list, if that is what the search finds`() {
        start()
        val rare = own<Apps>("apps").run { all.first { it !in dock } }
        lock(rare.packageName)
        leave()
        comeBack()
        known()
        choices.blinds = true
        settle()
        assertFalse("not in the dock", shut)
        rule.onNode(SemanticsMatcher("home") { node -> node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label == "App list" } })
            .performCustomAccessibilityActionWithLabel("App list")
        settle()
        assertTrue(shut)
        val field = rule.onNode(hasSetTextAction())
        field.performTextInput(own<Apps>("apps").dock[0].name)
        settle()
        assertFalse(shut)
        field.performTextClearance()
        settle()
        assertTrue(shut)
    }

    @Test
    fun `or on the page of hidden and locked apps`() {
        start()
        choices.hidden = setOf(own<Apps>("apps").all[0].id)
        leave()
        comeBack()
        settings()
        press("Hide and lock")
        assertFalse(shut)
        press("Privacy display")
        shot("privacy")
        assertTrue(shut)
        press("Add apps")
        assertFalse("nothing hidden or locked here yet", shut)
        find("Hide ${own<Apps>("apps").all[0].name}").performClick()
        settle()
        assertTrue(shut)
        back()
        assertTrue(shut)
        press("Privacy display")
        assertFalse(shut)
        press("Privacy display")
        back()
        assertFalse(shut)
    }

    @Test
    fun `other phones have no switch for it`() {
        there = false
        start()
        settings()
        press("Hide and lock")
        rule.onNode(hasText("Privacy display")).assertDoesNotExist()
    }

    private companion object {
        var there = false
        var shut = false
    }
}
