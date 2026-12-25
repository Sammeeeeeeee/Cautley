package app.cautley

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What is asked once, before the guide. */
@Config(sdk = [36])
class SetupTest : Rig() {
    override fun prepare() {
        app.getSharedPreferences("home", 0).edit().clear().commit()
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR)
        if (System.getenv("NIGHT") != null) RuntimeEnvironment.setQualifiers("+night")
    }

    private fun shows(text: String) = rule.onNode(hasText(text)).assertIsDisplayed()
    private fun gone(text: String) = rule.onNode(hasText(text)).assertDoesNotExist()
    private fun press(text: String) {
        rule.onNode(hasText(text) and hasClickAction()).performClick()
        settle()
    }
    private fun lock() = Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, ComponentName(app, Lock::class.java).flattenToString())
    private fun notices() = shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationListenerAccessGranted(ComponentName(app, Notices::class.java), true)

    /** Away to Android's settings, and back. */
    private fun away() {
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        start()
    }

    @Test
    fun `it lists what is missing, and what has been allowed since`() {
        start()
        shot("setup")
        shows("Permissions")
        for (name in listOf("Notifications", "Calendar events", "Double tap to lock")) shows(name)
        gone("Most used apps")
        gone("Home app")
        press("Double tap to lock")
        away()
        shot("setup blocked")
        shows("Blocked? In App info, tap ⋮, then “Allow restricted settings”")
        lock()
        notices()
        away()
        shot("setup allowed")
        assertEquals(1, rule.onAllNodes(hasText("Allow")).fetchSemanticsNodes().size)
        gone("Blocked? In App info, tap ⋮, then “Allow restricted settings”")
        shows("Notifications")
        press("Start guide")
        gone("Permissions")
        rule.mainClock.advanceTimeBy(1500)
        shows("Swipe up to search")
        assertTrue(choices.asked)
    }

    @Test
    fun `the status bar is dark on it, even over a dark wallpaper`() {
        fun dark() = rule.activity.window.let { WindowCompat.getInsetsController(it, it.decorView).isAppearanceLightStatusBars }
        start()
        hang(Wall.Moon)
        assertTrue(dark())
        press("Start guide")
        gone("Permissions")
        assertFalse(dark())
    }

    @Test
    fun `whoever updates sees it once, without the guide`() {
        choices.guided = true
        restart()
        press("Done")
        gone("Permissions")
        gone("Swipe up to search")
        restart()
        gone("Permissions")
    }

    @Test
    fun `with a screen reader it is there, and the guide is not`() {
        shadowOf(app.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
        restart()
        press("Done")
        gone("Swipe up to search")
        assertFalse(choices.guided)
    }

    @Test
    fun `with nothing missing there is no page`() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        lock()
        notices()
        restart()
        gone("Permissions")
        rule.mainClock.advanceTimeBy(1500)
        shows("Swipe up to search")
    }
}
