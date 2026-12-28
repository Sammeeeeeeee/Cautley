package app.cautley

import android.app.Application
import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.graphics.Rect
import android.os.Build
import android.os.Process
import android.service.notification.StatusBarNotification
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowApplicationPackageManager
import org.robolectric.util.ReflectionHelpers
import java.io.File

/** Locking is up to Android: Cautley only asks for it, and only where Android can. */
@Config(sdk = [37], shadows = [AppLockTest.Phone::class])
class AppLockTest : Rig() {
    @Implements(className = "android.app.ApplicationPackageManager")
    class Phone : ShadowApplicationPackageManager() {
        @Implementation
        fun getEnableAppLockIntentForPackage(name: String, on: Boolean): PendingIntent =
            PendingIntent.getActivity(ApplicationProvider.getApplicationContext<Application>(), if (on) 1 else 0, Intent(ASK).putExtra("app", name).putExtra("on", on), PendingIntent.FLAG_IMMUTABLE)

        @Implementation
        fun isAppArchivable(name: String) = archivable
    }

    override fun prepare() {
        placed = intArrayOf(4)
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
    fun `what is locked is neither written down nor suggested`() {
        can(lock = true, locked = true)
        start()
        val apps = own<Apps>("apps")
        rule.waitUntil(20_000) { settle(); apps.dock.any { it.name == "Browser" } }
        done { apps.suggest(true) }
        for (name in listOf("Browser", "Phone")) {
            rule.runOnUiThread { apps.open(apps.all.first { it.name == name }, Rect(), null) }
            for (state in listOf(Lifecycle.State.CREATED, Lifecycle.State.RESUMED)) rule.activityRule.scenario.moveToState(state)
        }
        val file = File(app.filesDir, "habits")
        rule.waitUntil(20_000) { settle(); "app.phone" in file.readText() }
        assertFalse("app.browser" in file.readText())
        assertFalse(apps.dock.any { it.name == "Browser" })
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
    fun `where Android has no lock the button is grey`() {
        can(lock = false)
        hold()
        shot("without")
        rule.onNode(hasText("Hide")).assertExists()
        rule.onNode(hasText("Lock")).assertIsNotEnabled().performClick()
        settle()
        rule.onNode(hasText("Hide")).assertExists()
        assertNull(asked())
    }

    @Test
    fun `one page in Settings has what is hidden or locked, and adds more`() {
        can(lock = true)
        settings()
        shot("line")
        press("Hide and lock")
        shot("none")
        find("Hide Phone").assertDoesNotExist()
        press("Add apps")
        find("Lock Maps").assertIsNotEnabled()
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
        press("Hide and lock")
        find("Hide Phone").assertDoesNotExist()
        find("Unlock Browser").assertExists()
    }

    @Test
    fun `Android is only asked again what is locked while that matters`() {
        fun comeBack() {
            for (state in listOf(Lifecycle.State.CREATED, Lifecycle.State.RESUMED)) rule.activityRule.scenario.moveToState(state)
            repeat(5) { settle(); Thread.sleep(50) }
        }
        can(lock = true)
        start()
        val apps = own<Apps>("apps")
        rule.waitUntil(20_000) { settle(); apps.locks.isNotEmpty() }
        can(lock = true, locked = true)
        comeBack()
        assertTrue("nobody wants to know", apps.away.isEmpty())
        // Something live from it would give it away, so now it matters.
        val ears = Robolectric.buildService(Notices::class.java).create().get()
        val live = Notification.Builder(app, "a").setSmallIcon(android.R.drawable.ic_delete).setContentTitle("Washing").setOngoing(true).build().apply { flags = flags or Notification.FLAG_PROMOTED_ONGOING }
        @Suppress("DEPRECATION")
        ears.onNotificationPosted(StatusBarNotification("app.browser", "app.browser", 1, null, 10_100, 0, 0, live, Process.myUserHandle(), NOON))
        assertEquals(1, Notices.lives.size)
        assertTrue("not before it is known", apps.lives.isEmpty())
        rule.waitUntil(20_000) { settle(); apps.away.size == 1 }
        assertTrue(apps.lives.isEmpty())
        ears.onListenerDisconnected()
        settings()
        press("Hide and lock")
        find("Unlock Browser").assertExists()
        can(lock = true)
        comeBack()
        // It stays on the page, in case of a slip.
        find("Lock Browser").assertExists()
        repeat(2) { back() }
        done { apps.suggest(true) }
        can(lock = true, locked = true)
        comeBack()
        assertEquals(1, apps.away.size)
    }

    @Test
    fun `what is hidden stays hidden when it changes its icon`() {
        start()
        val apps = own<Apps>("apps")
        fun list() = apps.all.map(App::packageName)
        done { for (name in listOf("app.maps", "app.phone")) apps.hide(apps.all.first { it.packageName == name }, true) }
        // A new icon is another way in, and the old one goes. This one is there for good, beside the first.
        for (name in listOf("Maps", "Browser", "Phone")) install(name, 0, entry = "Dark")
        gone = setOf(ComponentName("app.maps", "app.maps.Main"), ComponentName("app.browser", "app.browser.Main"))
        shadowOf(app.getSystemService(LauncherApps::class.java)).notifyPackageAdded("app.maps")
        rule.waitUntil(20_000) { settle(); "app.phone" in list() }
        assertEquals(listOf("app.browser", "app.camera", "app.messages", "app.phone"), list().sorted())
        assertEquals(setOf("app.maps/.Dark0", "app.phone/.Main0"), choices.hidden)
        // The same name for somebody else at work is not theirs.
        choices.hidden = setOf("app.camera/.Main10")
        done { apps.refresh() }
        assertTrue("app.camera" in list())
    }

    @Test
    fun `a phone that cannot lock says so`() {
        can(lock = false)
        settings()
        press("Hide and lock")
        rule.onNode(hasText("This phone can’t lock apps yet")).assertIsDisplayed()
        press("Add apps")
        shot("hiding")
        find("Hide Browser").assertExists()
        find("Lock Browser").assertIsNotEnabled()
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
        var archivable = false
    }
}
