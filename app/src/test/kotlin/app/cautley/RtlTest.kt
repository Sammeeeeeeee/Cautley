package app.cautley

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Process
import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color as PaintColor
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import kotlin.math.abs

/** On a phone that is read from the right, everything still lies where it is drawn. */
@Config(qualifiers = "ar-rEG-ldrtl-w360dp-h780dp-xxhdpi")
class RtlTest : Rig() {
    private val colours = mapOf("Phone" to 0xFF2E7D32, "Messages" to 0xFF1565C0, "Browser" to 0xFFEF6C00, "Camera" to 0xFF6A1B9A, "Maps" to 0xFFC62828).mapValues { it.value.toInt() }
    private val weather = ComponentName("app.maps", "app.maps.Weather")

    /** Where the icon of this colour is, below [top]. */
    private fun Bitmap.at(colour: Int, top: Int): Offset? {
        val all = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
        fun near(one: Int, other: Int) = abs(Color.red(one) - Color.red(other)) < 14 && abs(Color.green(one) - Color.green(other)) < 14 && abs(Color.blue(one) - Color.blue(other)) < 14
        val seen = (top * width until all.size).filter { near(all[it], colour) }
        return if (seen.size < 800) null else Offset(seen.map { it % width }.average().toFloat(), seen.map { it / width }.average().toFloat())
    }

    private fun begin() {
        choices.homeIcons = REAL
        start()
        done { own<Apps>("apps").draw() }
        rule.mainClock.advanceTimeBy(3000)
        settle()
    }

    private fun opened(): String? = generateSequence { shadowOf(app).nextStartedActivity }.lastOrNull()?.component?.packageName

    @Test
    fun `each icon in the dock opens the app it shows`() {
        begin()
        val dock = look().run { colours.mapNotNull { (name, colour) -> at(colour, height * 8 / 10)?.let { name to it } } }
        assertTrue("$dock", dock.size >= 4)
        opened()
        for ((name, at) in dock) {
            rule.onRoot().performTouchInput { click(at) }
            repeat(3) { settle(); Thread.sleep(50) }
            assertEquals("app.${name.lowercase()}", opened())
        }
    }

    @Test
    fun `every row of the list has its icon on the same side`() {
        begin()
        rule.onRoot().performTouchInput { swipeUp(height * .6f, height * .1f, 200) }
        rule.mainClock.advanceTimeBy(3000)
        settle()
        shot("rtl")
        val rows = look().run { colours.values.mapNotNull { at(it, 0)?.x } }
        assertEquals(colours.size, rows.size)
        assertTrue("$rows", rows.max() - rows.min() < 12)
    }

    @Test
    fun `a widget goes the way of the phone`() {
        shadowOf(app.getSystemService(AppWidgetManager::class.java)).run {
            addInstalledProvider(AppWidgetProviderInfo().apply {
                provider = weather
                ReflectionHelpers.setField(this, "providerInfo", ActivityInfo().apply { applicationInfo = ApplicationInfo().apply { uid = Process.myUid() } })
            })
            bindAppWidgetId(7, weather)
        }
        start()
        val view = own<Widgets>("widgets").view(7, Palette(PaintColor.White, PaintColor.Black, PaintColor.Black, false))
        assertEquals(View.LAYOUT_DIRECTION_RTL, view.layoutDirection)
        assertTrue(Week(app, NOON).back)
    }
}
