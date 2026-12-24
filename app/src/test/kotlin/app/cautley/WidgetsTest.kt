package app.cautley

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.os.Process
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers

/** Widgets have a number from Android, which may change its mind about them. */
class WidgetsTest : Rig() {
    private val widgets: Widgets get() = own("widgets")
    private val shadow get() = shadowOf(app.getSystemService(AppWidgetManager::class.java))
    private val kinds = listOf("Weather", "Clock").map { ComponentName("app.maps", "app.maps.$it") }

    override fun prepare() {
        for (kind in kinds) shadow.addInstalledProvider(AppWidgetProviderInfo().apply {
            provider = kind
            widgetCategory = AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN
            ReflectionHelpers.setField(this, "providerInfo", ActivityInfo().apply { applicationInfo = ApplicationInfo().apply { uid = Process.myUid() } })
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
