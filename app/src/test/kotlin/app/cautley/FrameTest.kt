package app.cautley

import android.app.Notification
import android.app.NotificationManager
import android.app.RemoteInput
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Process
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit

/** Whatever moves is only drawn again. To compose it again for every frame looks the same, and costs power. */
@OptIn(InternalComposeTracingApi::class)
class FrameTest : Rig() {
    private val visit: Visit get() = own("visit")
    private var frame = 0
    /** In which frames each of ours was composed. */
    private val composed = HashMap<String, HashSet<Int>>()

    private fun pass(frames: Int) = repeat(frames) {
        frame++
        rule.mainClock.advanceTimeBy(16)
        ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
    }

    private fun home() = rule.runOnUiThread {
        visit.called = SystemClock.uptimeMillis()
        visit.calls++
    }

    @After
    fun stop() = Composer.setTracer(null)

    private fun trace() {
        start()
        rule.mainClock.autoAdvance = false
        pass(120)
        Composer.setTracer(object : CompositionTracer {
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                if ("app.cautley" in info) composed.getOrPut(info, ::HashSet) += frame
            }
            override fun traceEventEnd() {}
            override fun isTraceInProgress() = true
        })
    }

    /** Somebody waits who has always had an answer. */
    private fun waits() {
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationListenerAccessGranted(ComponentName(app, Notices::class.java), true)
        val owner = Notices.owner("app.messages", Process.myUserHandle())
        File(app.filesDir, "errands").writeText((1..12).joinToString("\n") { (NOON - it * 7_200_000L).let { at -> "came\t$at\t$at\t0\t$owner%7CRobin\ndid\t${at + 120_000}\t${at + 150_000}\t60\t$owner%7CRobin" } })
        choices.errands = true
        val ears = Robolectric.buildService(Notices::class.java).create().get()
        val says = Notification.Builder(app, "a").setSmallIcon(Icon.createWithResource(app, R.drawable.ic_c)).setContentTitle("Robin").setCategory(Notification.CATEGORY_MESSAGE).setWhen(visit.now)
            .addAction(Notification.Action.Builder(null, "Reply", null).addRemoteInput(RemoteInput.Builder("says").build()).build()).build()
        shadowOf(ears).addActiveNotification(@Suppress("DEPRECATION") StatusBarNotification("app.messages", "app.messages", 1, null, 10_100, 0, 0, says, Process.myUserHandle(), visit.now))
        start()
        ears.onListenerConnected()
        rule.waitUntil(20_000) { settle(); own<Apps>("apps").certain(visit.now).isNotEmpty() }
        find("Robin, Messages").assertExists()
    }

    private fun come() = rule.runOnUiThread {
        visit.leavings++
        visit.now += 60_000
        visit.since = SystemClock.uptimeMillis()
        visit.arrivals++
    }

    @Test
    fun `coming home composes the clock again, and not all that is around it`() = comes()

    @Test
    fun `nor with something suggested`() {
        waits()
        comes()
    }

    private fun comes() {
        trace()
        rule.runOnUiThread { visit.covered = true }
        pass(2)
        come()
        pass(2)
        rule.runOnUiThread { visit.covered = false }
        pass(100)
        val names = composed.keys.map { it.substringBefore(" (").substringAfterLast('.') }
        assertTrue("Clock" in names)
        assertEquals(emptyList<String>(), names.filter { it in listOf("Launcher", "AppList", "TopApps", "Backdrop", "Floor", "rememberTop") })
    }

    @Test
    fun `nothing is composed again for every frame`() = moves()

    @Test
    fun `nothing is with something suggested, either`() {
        waits()
        moves()
    }

    private fun moves() {
        trace()
        val moves = listOf(
            "coming home" to ::come,
            "the widgets" to { find("Widgets").performClick(); Unit },
            "away with them" to ::home,
            "the list" to {
                rule.onRoot().performTouchInput { down(Offset(width / 2f, height * .7f)) }
                for (i in 1..20) {
                    rule.onRoot().performTouchInput { moveBy(Offset(0f, -height * .02f)) }
                    pass(1)
                }
                rule.onRoot().performTouchInput { up() }
                Unit
            },
            "away with it" to ::home,
            "the editor" to { rule.onNode(CLOCK).performTouchInput { longClick() }; Unit },
            "away with that" to ::home,
        )
        val often = moves.flatMap { (says, move) ->
            composed.clear()
            move()
            pass(100)
            composed.filter { it.value.size > 8 }.map { "$says: ${it.key} in ${it.value.size} frames" }
        }
        assertEquals(emptyList<String>(), often)
    }
}
