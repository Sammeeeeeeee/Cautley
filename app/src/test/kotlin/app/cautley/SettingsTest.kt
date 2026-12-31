package app.cautley

import android.app.UiModeManager
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSensor
import java.io.ByteArrayOutputStream
import java.io.IOException

class SettingsTest : Rig() {
    private val usual = Forecast.ask
    @Before fun hush() { Forecast.ask = { throw IOException() } }
    @After fun leave() { Forecast.ask = usual }

    /** With all the switches there can be. */
    override fun prepare() = shadowOf(app.getSystemService(SensorManager::class.java)).addSensor(ShadowSensor.newInstance(Sensor.TYPE_GYROSCOPE))

    private fun settings() {
        start()
        rule.onRoot().performTouchInput { longClick(Offset(centerX, height * .15f)) }
        settle()
        shot("settings")
    }
    private fun shows(text: String) = rule.onNode(hasText(text)).assertIsDisplayed()
    private fun press(text: String) {
        rule.onNode(hasText(text) and hasClickAction()).performScrollTo().performClick()
        settle()
    }
    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    @Test
    fun `it all fits on one screen, and every page leads back`() {
        choices.weather = true
        settings()
        for (room in listOf("Weather options", "World time", "Widgets", "Looks", "Search", "Hide and lock", "Gestures", "Permissions", "About")) {
            shows(room)
            press(room)
            shot(room)
            rule.onNode(hasText("Settings")).assertDoesNotExist()
            back()
            shows("Settings")
        }
        press("Icons")
        shot("Icons")
        press("Original")
        assertEquals(REAL, choices.homeIcons)
        tap("Back")
        press("About")
        for (room in listOf("Licences", "Wallpaper credits")) {
            press(room)
            shot(room)
            back()
            shows("What’s new")
        }
        val file = Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, "1")
        val saved = ByteArrayOutputStream()
        shadowOf(app.contentResolver).registerOutputStream(file, saved)
        press("Debugging")
        shot("Debugging")
        press("Export usage data")
        rule.waitUntil(20_000) { settle(); saved.size() > 0 }
        settle()
        assertTrue("$saved".startsWith("Cautley "))
        shadowOf(app).nextStartedActivity.run {
            assertEquals(Intent.ACTION_CHOOSER, action)
            assertEquals(file, getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        }
        back()
        back()
        back()
        rule.onNode(hasText("Settings")).assertDoesNotExist()
    }

    @Test
    fun `double tap to lock has no switch, only its permission`() {
        settings()
        for (room in listOf("Gestures", "Permissions")) {
            rule.onNode(hasText("Double tap to lock")).assertDoesNotExist()
            press(room)
            rule.onNode(hasText("Double tap to lock") and isToggleable()).assertDoesNotExist()
            shows("Double tap to lock")
            back()
        }
    }

    @Test
    fun `dark stays dark, whatever the phone does`() {
        settings()
        tap("Dark")
        assertEquals(Shade.Dark, choices.shade)
        assertEquals(UiModeManager.MODE_NIGHT_YES, shadowOf(app.getSystemService(UiModeManager::class.java)).applicationNightMode)
    }
}
