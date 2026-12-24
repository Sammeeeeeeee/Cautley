package app.cautley

import android.app.UiModeManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.Shadows.shadowOf

class SettingsTest : Rig() {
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
        settings()
        for (room in listOf("Widgets", "Looks", "Search", "Hidden apps", "Gestures", "Permissions", "Backup", "About")) {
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
        back()
        back()
        rule.onNode(hasText("Settings")).assertDoesNotExist()
    }

    @Test
    fun `dark stays dark, whatever the phone does`() {
        settings()
        tap("Dark")
        assertEquals(Shade.Dark, choices.shade)
        assertEquals(UiModeManager.MODE_NIGHT_YES, shadowOf(app.getSystemService(UiModeManager::class.java)).applicationNightMode)
    }

    @Test
    fun `the app lock line is grey until the phone has one`() {
        settings()
        rule.onNode(hasText("App lock")).assertIsNotEnabled()
        back()
        val page = ComponentName("com.android.lock", "com.android.lock.Page")
        shadowOf(app.packageManager).run {
            addActivityIfNotPresent(page)
            addIntentFilterForActivity(page, IntentFilter("android.settings.APP_LOCK_SETTINGS").apply { addCategory(Intent.CATEGORY_DEFAULT) })
        }
        settings()
        press("App lock")
        assertEquals("android.settings.APP_LOCK_SETTINGS", generateSequence { shadowOf(app).nextStartedActivity }.last().action)
    }
}
