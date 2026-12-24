package app.cautley

import android.app.Application
import android.app.PendingIntent
import android.appwidget.AppWidgetHost
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.os.Build
import android.os.Process
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAppWidgetHost
import org.robolectric.shadows.ShadowApplicationPackageManager
import org.robolectric.util.ReflectionHelpers

/** Locking is up to Android: Cautley only asks for it, and only where Android can. */
@Config(sdk = [37], shadows = [AppLockTest.Phone::class, AppLockTest.Host::class])
class AppLockTest : Rig() {
    @Implements(className = "android.app.ApplicationPackageManager")
    class Phone : ShadowApplicationPackageManager() {
        @Implementation
        fun getEnableAppLockIntentForPackage(name: String, on: Boolean): PendingIntent =
            PendingIntent.getActivity(ApplicationProvider.getApplicationContext<Application>(), if (on) 1 else 0, Intent(ASK).putExtra("app", name).putExtra("on", on), PendingIntent.FLAG_IMMUTABLE)

        @Implementation
        fun isAppArchivable(name: String) = archivable
    }

    @Implements(AppWidgetHost::class)
    class Host : ShadowAppWidgetHost() {
        @Implementation
        fun getAppWidgetIds() = here
    }

    override fun prepare() {
        here = intArrayOf(4)
        archivable = false
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT_FULL", Build.VERSION_CODES_FULL.CINNAMON_BUN_2)
    }

    private fun can(lock: Boolean, locked: Boolean = false) {
        val info = ApplicationInfo().apply { packageName = "app.browser"; isAppLockSupported = lock; isAppLockEnabled = locked }
        shadowOf(app.getSystemService(LauncherApps::class.java)).addApplicationInfo(Process.myUserHandle(), "app.browser", info)
    }

    private fun hold() {
        start()
        find("Browser").performTouchInput { longClick() }
        settle()
    }

    private fun press(text: String) {
        rule.onNode(hasText(text) and hasClickAction()).performClick()
        settle()
    }

    private fun settings() {
        start()
        rule.onRoot().performTouchInput { longClick(Offset(centerX, height * .15f)) }
        settle()
    }

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    private fun asked() = generateSequence { shadowOf(app).nextStartedActivity }.lastOrNull { it.action == ASK }?.run { getStringExtra("app") to getBooleanExtra("on", false) }

    @Test
    fun `an app can be locked`() {
        can(lock = true)
        hold()
        shot("lock")
        press("Lock")
        assertEquals("app.browser" to true, asked())
    }

    @Test
    fun `and unlocked`() {
        can(lock = true, locked = true)
        hold()
        shot("unlock")
        press("Unlock")
        assertEquals("app.browser" to false, asked())
    }

    @Test
    fun `with everything in it the menu has two rows`() {
        archivable = true
        can(lock = true)
        hold()
        shot("everything")
        for (name in listOf("Favourite", "Icon", "Lock", "Hide", "Info", "Archive", "Uninstall")) rule.onNode(hasText(name)).assertIsDisplayed()
    }

    @Test
    @Config(fontScale = 1.5f)
    fun `large words fit in the menu`() {
        archivable = true
        can(lock = true)
        hold()
        shot("large")
    }

    @Test
    fun `where Android has no lock there is no button`() {
        can(lock = false)
        hold()
        shot("without")
        rule.onNode(hasText("Hide")).assertExists()
        rule.onNode(hasText("Lock")).assertDoesNotExist()
        assertNull(asked())
    }

    @Test
    fun `one page in Settings has what is hidden or locked, and adds more`() {
        can(lock = true)
        settings()
        shot("line")
        press("Hidden and locked apps")
        shot("none")
        find("Hide Phone").assertDoesNotExist()
        press("Add apps")
        find("Lock Maps").assertDoesNotExist()
        tap("Lock Browser")
        assertEquals("app.browser" to true, asked())
        can(lock = true, locked = true)
        rule.activityRule.scenario.run {
            moveToState(Lifecycle.State.STARTED)
            moveToState(Lifecycle.State.RESUMED)
        }
        rule.waitUntil(20_000) { settle(); rule.onAllNodes(hasContentDescription("Unlock Browser")).fetchSemanticsNodes().isNotEmpty() }
        find("Search apps").performTextInput("pho")
        settle()
        find("Unlock Browser").assertDoesNotExist()
        tap("Hide Phone")
        assertEquals(1, choices.hidden.size)
        shot("search")
        find("Search apps").performTextClearance()
        settle()
        shot("add")
        back()
        shot("page")
        find("Hide Maps").assertDoesNotExist()
        tap("Unlock Browser")
        assertEquals("app.browser" to false, asked())
        tap("Show Phone")
        assertTrue(choices.hidden.isEmpty())
        find("Hide Phone").assertExists()
        back()
        press("Hidden and locked apps")
        find("Hide Phone").assertDoesNotExist()
        find("Unlock Browser").assertExists()
    }

    @Test
    fun `a phone that cannot lock only speaks of hiding`() {
        can(lock = false)
        settings()
        press("Hidden apps")
        press("Add apps")
        shot("hiding")
        find("Hide Browser").assertExists()
        find("Lock Browser").assertDoesNotExist()
    }

    @Test
    fun `a widget Android takes away leaves no empty place`() {
        start()
        choices.widgets = mapOf(4 to 128, 5 to 64)
        rule.activityRule.scenario.run {
            moveToState(Lifecycle.State.CREATED)
            moveToState(Lifecycle.State.RESUMED)
        }
        settle()
        assertEquals(setOf(4), choices.widgets.keys)
    }

    private companion object {
        const val ASK = "ask"
        var here = intArrayOf()
        var archivable = false
    }
}
