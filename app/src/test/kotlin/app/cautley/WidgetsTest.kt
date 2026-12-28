package app.cautley

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.os.Process
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.core.os.bundleOf
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.TimeUnit

/** Widgets have a number from Android, which may change its mind about them. The weather asks whether it can be seen. */
class WidgetsTest : Rig() {
    private val widgets: Widgets get() = own("widgets")
    private val shadow get() = shadowOf(app.getSystemService(AppWidgetManager::class.java))
    private val kinds = listOf("Weather", "Clock").map { ComponentName("app.maps", "app.maps.$it") }

    override fun prepare() {
        for (kind in kinds) shadow.addInstalledProvider(AppWidgetProviderInfo().apply {
            provider = kind
            widgetCategory = AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN
            ReflectionHelpers.setField(this, "providerInfo", ActivityInfo().apply {
                applicationInfo = ApplicationInfo().apply { uid = Process.myUid() }
                if (kind == kinds[0]) metaData = bundleOf(Widgets.SEEN to true)
            })
        })
    }

    /** Lets the launcher have the one it asked for. */
    private fun allow(asked: Intent) {
        shadow.bindAppWidgetId(asked.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1), asked.getParcelableExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, ComponentName::class.java))
        rule.runOnUiThread { shadowOf(rule.activity).receiveResult(asked, Activity.RESULT_OK, null) }
        settle()
    }
    private fun asked() = shadowOf(rule.activity).nextStartedActivityForResult.intent
    private fun moved(vararg to: Pair<Int, Int>, host: Int = Widgets.HOST) {
        app.sendBroadcast(
            Intent(AppWidgetManager.ACTION_APPWIDGET_HOST_RESTORED).setPackage(app.packageName).putExtra(AppWidgetManager.EXTRA_HOST_ID, host)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OLD_IDS, to.map { it.first }.toIntArray()).putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, to.map { it.second }.toIntArray()),
        )
        settle()
    }

    @Test
    fun `one that is being set up is added even if the home screen was rebuilt`() {
        start()
        // Two at once, as from a look. The question about the first is still open.
        rule.runOnUiThread { widgets.bring(kinds.joinToString("\n") { "${it.flattenToString()} 150" }) }
        settle()
        val first = asked()
        rule.activityRule.scenario.recreate()
        start()
        shadow.bindAppWidgetId(first.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1), kinds[0])
        rule.runOnUiThread { widgets.result(7, Activity.RESULT_OK) }
        settle()
        allow(asked())
        assertEquals(kinds.map { it to 150 }, choices.widgets.map { (id, tall) -> widgets.info(id)?.provider to tall })
    }

    private fun seen() = choices.widgets.keys.map { id -> app.getSystemService(AppWidgetManager::class.java).getAppWidgetOptions(id).run { if (containsKey(Widgets.SEEN)) getBoolean(Widgets.SEEN) else null } }
    private fun swipe() {
        val dock = find("Widgets").fetchSemanticsNode().boundsInRoot
        rule.onRoot().performTouchInput { swipe(Offset(right * .8f, dock.top - dock.height), Offset(right * .2f, dock.top - dock.height)) }
        settle()
    }
    private fun pass(time: Long) {
        ShadowLooper.idleMainLooper(time, TimeUnit.MILLISECONDS)
        rule.mainClock.advanceTimeBy(time)
        settle()
    }

    @Test
    fun `one that asks is told whether it can be seen`() {
        for ((id, kind) in mapOf(1 to 0, 2 to 1, 3 to 0)) shadow.bindAppWidgetId(id, kinds[kind])
        placed = intArrayOf(1, 2, 3)
        choices.widgets = mapOf(1 to 128, 2 to 128, 3 to 128)
        rule.activityRule.scenario.recreate()
        start()
        val none = listOf(false, null, false)
        assertEquals("the panel is closed", none, seen())
        tap("Widgets")
        pass(1000)
        assertEquals("the player comes first", none, seen())
        swipe()
        pass(1000)
        assertEquals(listOf(true, null, false), seen())
        swipe()
        pass(1000)
        assertEquals("another one is in its place", none, seen())
        swipe()
        pass(1000)
        assertEquals(listOf(false, null, true), seen())
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals("an app is open", none, seen())
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        pass(1000)
        assertEquals("the panel closed meanwhile", none, seen())
        tap("Widgets")
        pass(1000)
        assertEquals(listOf(false, null, true), seen())
        pass(11_000)
        assertEquals("the panel closed by itself", none, seen())
    }

    @Test
    fun `an answer to nothing adds nothing`() {
        start()
        rule.runOnUiThread { widgets.result(7, Activity.RESULT_OK) }
        settle()
        assertTrue(choices.widgets.isEmpty())
    }

    @Test
    fun `on another phone they get other numbers`() {
        choices.widgets = mapOf(12 to 128, 13 to 64)
        // A new number may be another's old one.
        placed = intArrayOf(13, 14)
        moved(12 to 1, 13 to 2, host = 5)
        moved(12 to 13, 13 to 14)
        assertEquals(listOf(13 to 128, 14 to 64), choices.widgets.toList())
        start()
        assertEquals(listOf(13 to 128, 14 to 64), choices.widgets.toList())
    }

    @Test
    fun `even if the home screen was there first`() {
        choices.widgets = mapOf(12 to 128, 13 to 64)
        placed = intArrayOf(21, 22)
        rule.activityRule.scenario.recreate()
        start()
        assertTrue(choices.widgets.isEmpty())
        moved(12 to 21, 13 to 22)
        assertEquals(listOf(21 to 128, 22 to 64), choices.widgets.toList())
    }
}
