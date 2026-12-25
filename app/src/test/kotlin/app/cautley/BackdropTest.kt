package app.cautley

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.core.view.WindowCompat
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The wallpaper shows behind the list, however light or dark the phone and the photo are. */
class BackdropTest : Rig() {
    private fun behind(wall: Wall, name: String) {
        start()
        hang(wall)
        settle()
        rule.onRoot().performTouchInput { swipeUp(height * .6f, height * .2f) }
        settle()
        shot(name)
        // Beside the apps and above the search there is only the wallpaper.
        val lights = look().run { (width * 7 / 10 until width step width / 20).flatMap { x -> (height / 20 until height * 17 / 20 step height / 40).map { y -> Color(getPixel(x, y)).luminance() } } }
        val seen = (lights.max() + .05f) / (lights.min() + .05f)
        assertTrue("only $seen between its lightest and its darkest", seen > 1.5f)
    }

    @Test fun `a dark photo by day`() = behind(Wall.Sierra, "dark by day")
    @Test fun `a light one by day`() = behind(Wall.Fuji, "light by day")
    @Test @Config(qualifiers = "+night") fun `a dark photo at night`() = behind(Wall.Sierra, "dark at night")

    @Test
    fun `the status bar goes by the wallpaper when dark mode ends too`() {
        fun dark() = rule.activity.window.let { WindowCompat.getInsetsController(it, it.decorView).isAppearanceLightStatusBars }
        fun turns(mode: String) {
            RuntimeEnvironment.setQualifiers(mode)
            rule.runOnUiThread { app.resources.configuration.let { rule.activity.onConfigurationChanged(it); rule.activity.window.decorView.dispatchConfigurationChanged(it) } }
            settle()
        }
        start()
        hang(Wall.Moon)
        assertFalse(dark())
        turns("+night")
        assertFalse(dark())
        turns("+notnight")
        assertFalse(dark())
    }
}
