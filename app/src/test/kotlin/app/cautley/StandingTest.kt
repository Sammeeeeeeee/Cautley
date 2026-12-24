package app.cautley

import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageInstaller
import android.graphics.Color
import android.os.Handler
import android.os.Process
import android.util.Pair
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLauncherApps
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.TimeUnit

/** What Android and the stores do with an app shows on its icon. */
class StandingTest : Rig() {
    private val user = Process.myUserHandle()
    private val stores get() = app.packageManager.packageInstaller

    private fun pause(on: Boolean) {
        app.getSystemService(LauncherApps::class.java).getActivityList("app.browser", user).single().applicationInfo.run {
            flags = if (on) flags or ApplicationInfo.FLAG_SUSPENDED else flags and ApplicationInfo.FLAG_SUSPENDED.inv()
        }
        val names = arrayOf("app.browser")
        ReflectionHelpers.getStaticField<List<Pair<LauncherApps.Callback, Handler>>>(ShadowLauncherApps::class.java, "callbacks").toList().forEach {
            if (on) it.first.onPackagesSuspended(names, user) else it.first.onPackagesUnsuspended(names, user)
        }
        until { says() == if (on) "Paused" else null }
        rest()
    }

    private fun until(what: () -> Boolean) = rule.waitUntil(20_000) {
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        settle()
        what()
    }

    /** Long enough for a ring to come, fill and go. */
    private fun rest() {
        rule.mainClock.advanceTimeBy(1500)
        settle()
    }

    private fun download() = stores.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName("app.browser") })

    private fun reach(id: Int, much: Float) {
        shadowOf(stores).setSessionProgress(id, much)
        until { Apps.coming.values.singleOrNull() == much }
        rest()
    }

    private fun work(id: Int, on: Boolean) {
        ReflectionHelpers.setField(stores.getSessionInfo(id), "active", on)
        shadowOf(stores).setSessionActiveState(id, on)
        until { Apps.coming.isNotEmpty() == on }
    }

    private fun says() = find("Browser").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    private fun dock() = look().run { IntArray(width * 150).also { getPixels(it, 0, width, 0, height - 270, width, 150) } }

    /** Nothing else in the dock is as blue as the part of a ring that is full. */
    private fun ring() = dock().count { Color.blue(it) - Color.red(it) > 150 }

    @Test
    fun `an app fades while it is paused`() {
        start()
        val whole = dock()
        pause(true)
        assertTrue(differ(whole, dock()) > 1000)
        pause(false)
        assertEquals(0, differ(whole, dock()))
    }

    @Test
    fun `only Android answers a tap on a paused app`() {
        start()
        pause(true)
        val before = dock()
        tap("Browser")
        assertEquals("app.browser", shadowOf(app).nextStartedActivity.component?.packageName)
        assertEquals(0, differ(before, dock()))
        tap("Camera")
        assertTrue(differ(before, dock()) > 100_000)
    }

    @Test
    fun `a ring fills while an app is on its way`() {
        start()
        val id = download()
        reach(id, .2f)
        assertEquals("Downloading", says())
        val little = ring()
        assertTrue(little > 0)
        reach(id, .6f)
        assertTrue(ring() > 2 * little)
    }

    @Test
    fun `the ring goes once the app is here`() {
        start()
        val whole = dock()
        val id = download()
        reach(id, .9f)
        // As on a phone, it is still on Android's list when Android says that it is done.
        shadowOf(stores).run { stores.openSession(id); setSessionFails(id) }
        until { Apps.coming.isEmpty() }
        rest()
        assertNotNull(stores.getSessionInfo(id))
        assertNull(says())
        assertEquals(0, differ(whole, dock()))
    }

    @Test
    fun `a store that stops for a moment keeps its ring`() {
        start()
        val id = download()
        reach(id, .6f)
        val before = ring()
        work(id, false)
        assertEquals(before, ring())
        work(id, true)
        rest()
        assertEquals(before, ring())
        work(id, false)
        rest()
        assertEquals(0, ring())
    }

    @Test
    fun `nothing is asked of the stores while the launcher is out of sight`() {
        start()
        until { shadowOf(stores).allSessionCallbacks.size == 1 }
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        until { shadowOf(stores).allSessionCallbacks.isEmpty() }
        download()
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        until { says() == "Downloading" }
    }
}
