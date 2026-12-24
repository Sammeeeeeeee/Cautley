package app.cautley

import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.os.Build
import android.os.Process
import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers

/** Samsung's Privacy display is on for as long as something private is on the screen, and no longer. */
@Config(sdk = [37], shadows = [BlindsTest.Galaxy::class])
class BlindsTest : Rig() {
    @Implements(Blinds::class)
    class Galaxy {
        @Implementation
        fun getThere() = there

        @Implementation
        fun down(view: View) {
            shut = view.width > 0
        }

        @Implementation
        fun up(view: View) {
            shut = false
        }
    }

    override fun prepare() {
        there = true
        shut = false
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT_FULL", Build.VERSION_CODES_FULL.CINNAMON_BUN_2)
        val info = ApplicationInfo().apply { packageName = "app.browser"; isAppLockSupported = true; isAppLockEnabled = true }
        shadowOf(app.getSystemService(LauncherApps::class.java)).addApplicationInfo(Process.myUserHandle(), "app.browser", info)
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
    fun `the page can only be read from the front, if that is wanted`() {
        start()
        settings()
        press("Hidden and locked apps")
        assertFalse("not before it is asked for", shut)
        press(SWITCH)
        shot("privacy")
        assertTrue(shut)
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertFalse("in another app", shut)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        settle()
        assertTrue(shut)
        back()
        assertFalse("on any other page", shut)
        press("Hidden and locked apps")
        assertTrue(shut)
        press(SWITCH)
        assertFalse(shut)
    }

    @Test
    fun `other phones have no switch for it`() {
        there = false
        start()
        settings()
        press("Hidden and locked apps")
        rule.onNode(hasText(SWITCH)).assertDoesNotExist()
    }

    private companion object {
        const val SWITCH = "Privacy display on this page"
        var there = false
        var shut = false
    }
}
