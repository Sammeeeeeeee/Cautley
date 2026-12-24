package app.cautley

import android.content.Intent
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowBuild
import org.robolectric.shadows.ShadowUserManager
import org.robolectric.util.ReflectionHelpers

/** Work apps have a list of their own, one tap away from the other. */
class WorkTest : Rig() {
    private val users get() = app.getSystemService(UserManager::class.java)
    private val apps: Apps get() = own("apps")

    override fun prepare() {
        shadowOf(users).addProfile(0, 10, "Work", ShadowUserManager.FLAG_PROFILE or ShadowUserManager.FLAG_MANAGED_PROFILE)
        second = UserHandle.getUserHandleForUid(1_000_000)
        for (name in listOf("Mail", "Browser", "Files")) install(name, 0xFF1565C0.toInt(), user = second!!)
    }

    private fun swipe(up: Boolean) {
        rule.onRoot().performTouchInput { if (up) swipeUp(centerY, centerY / 3) else swipeDown(centerY / 2, centerY * 1.6f) }
        settle()
    }

    /** The first four rows are the dock's own, and only say what they are. */
    private fun there(name: String, times: Int) = rule.onAllNodes(hasText(name) or hasContentDescription(name)).assertCountEquals(times)

    private fun open(name: String) {
        rule.onNodeWithText(name).performClick()
        settle()
    }

    private fun type(what: String) {
        find("Search apps").performTextInput(what)
        settle()
    }

    @Test
    fun `work stays out of the dock and the list`() {
        start()
        assertFalse(apps.dock.any(App::work))
        swipe(up = true)
        there("Maps", 1)
        there("Files", 0)
    }

    @Test
    fun `the button leads to work and back`() {
        start()
        swipe(up = true)
        tap("Show work apps")
        there("Files", 1)
        there("Maps", 0)
        open("Files")
        assertEquals(second, whose)
        tap("Show personal apps")
        there("Files", 0)
        there("Maps", 1)
    }

    @Test
    fun `going home leaves work behind`() {
        start()
        val home = clock()
        swipe(up = true)
        tap("Show work apps")
        swipe(up = false)
        assertEquals(0, differ(home, clock()))
        swipe(up = true)
        there("Files", 0)
        find("Show work apps").assertIsDisplayed()
    }

    @Test
    fun `search finds both sides`() {
        start()
        swipe(up = true)
        type("fi")
        rule.onAllNodesWithContentDescription("Show work apps").assertCountEquals(0)
        open("Files")
        assertEquals(second, whose)
    }

    @Test
    fun `an app that is on both sides takes one row`() {
        start()
        swipe(up = true)
        type("bro")
        there("Browser", 1)
        open("Browser")
        assertEquals(Process.myUserHandle(), whose)
        tap("Browser, work")
        assertEquals(second, whose)
    }

    @Test
    fun `search at work finds the rest too`() {
        start()
        swipe(up = true)
        tap("Show work apps")
        tap("Search")
        there("Files", 1)
        type("ma")
        there("Maps", 1)
        there("Mail", 1)
        there("Files", 0)
    }

    @Test
    fun `work can be paused and resumed`() {
        fun says() = rule.onNodeWithText("Files").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
        start()
        swipe(up = true)
        tap("Show work apps")
        assertEquals("Work", says())
        open("Pause work")
        assertTrue(users.isQuietModeEnabled(second!!))
        rule.waitUntil(20_000) { settle(); apps.workPaused }
        settle()
        assertEquals("Work, Paused", says())
        open("Resume work")
        assertFalse(users.isQuietModeEnabled(second!!))
        rule.waitUntil(20_000) { settle(); !apps.workPaused }
    }

    @Test
    fun `a favourite comes home from work`() {
        start()
        // Icons may still be drawn, which ends on this very thread. So it must not be held up.
        MainScope().launch { apps.favourite(apps.work.first { it.name == "Files" }) }
        rule.waitUntil(20_000) { settle(); apps.dock.any(App::work) }
        settle()
        assertEquals(listOf("Files"), apps.dock.filter(App::work).map(App::name))
        tap("Files")
        assertEquals(second, whose)
    }

    @Test
    fun `search takes the place of the button once work is gone`() {
        start()
        swipe(up = true)
        tap("Show work apps")
        tap("Show personal apps")
        fun search() = find("Search").fetchSemanticsNode().boundsInRoot.center.x
        val before = search()
        second = null
        app.sendBroadcast(Intent(Intent.ACTION_MANAGED_PROFILE_REMOVED))
        rule.waitUntil(20_000) { settle(); apps.work.isEmpty() }
        settle()
        assertTrue("still at $before", search() > before + 100)
    }

    @Test
    fun `nothing is left of work once it is gone`() {
        start()
        swipe(up = true)
        tap("Show work apps")
        second = null
        app.sendBroadcast(Intent(Intent.ACTION_MANAGED_PROFILE_REMOVED))
        rule.waitUntil(20_000) { settle(); apps.work.isEmpty() }
        settle()
        there("Maps", 1)
        rule.onAllNodesWithContentDescription("Show work apps").assertCountEquals(0)
        rule.onAllNodesWithContentDescription("Show personal apps").assertCountEquals(0)
    }
}

/** Most phones have nothing to do with work, and nothing of it shows there. */
class NoWorkTest : Rig() {
    private val apps: Apps get() = own("apps")

    private fun list() {
        start()
        rule.onRoot().performTouchInput { swipeUp(centerY, centerY / 3) }
        settle()
        rule.onAllNodesWithContentDescription("Show work apps").assertCountEquals(0)
        assertTrue(apps.work.isEmpty())
    }

    /** The other side is only there once the launcher has started. */
    private fun comes() {
        app.sendBroadcast(Intent(Intent.ACTION_MANAGED_PROFILE_ADDED))
        rule.waitUntil(20_000) { settle(); apps.all.any { it.info.user == second } }
    }

    @Test
    fun `a phone without work has no button for it`() = list()

    @Test
    fun `a second copy of an app is not work`() {
        second = UserHandle.getUserHandleForUid(9_500_000)
        kind = UserManager.USER_TYPE_PROFILE_CLONE
        install("Messages", 0xFF1565C0.toInt(), user = second!!)
        comes()
        list()
        assertEquals(2, apps.all.count { it.name == "Messages" })
    }

    @Test
    fun `nor is a Secure Folder`() {
        ShadowBuild.setManufacturer("samsung")
        second = UserHandle.getUserHandleForUid(15_000_000)
        install("Files", 0xFF1565C0.toInt(), user = second!!)
        comes()
        list()
        assertEquals(1, apps.all.count { it.name == "Files" })
    }
}

/** Android 13 and 14 only tell who works by what they call the apps. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [EmployerTest.Names::class])
class EmployerTest {
    @Implements(UserManager::class)
    class Names : ShadowUserManager() {
        @Implementation
        fun getBadgedLabelForUser(label: CharSequence, user: UserHandle): CharSequence = "$before$label"
    }

    private fun works(called: String, maker: String = "Google", user: Int = 10): Boolean {
        before = called
        ShadowBuild.setManufacturer(maker)
        return Employer(RuntimeEnvironment.getApplication()).has(UserHandle.getUserHandleForUid(user * 100_000))
    }

    @Test
    fun `an older Android tells work from the rest`() {
        val now = Build.VERSION.SDK_INT
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", 34)
        try {
            for (it in listOf("Work ", "2nd Work ", "3rd Work ")) assertTrue(it, works(it))
            // A second copy has no name of its own on 13, and is a clone on 14.
            for (it in listOf("", "Clone ")) assertFalse(it, works(it))
            assertFalse("Secure Folder", works("Work ", "samsung", 150))
            assertTrue("work beside a Secure Folder", works("2nd Work ", "samsung"))
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", now)
        }
    }

    companion object {
        private var before = ""
    }
}
