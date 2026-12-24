package app.cautley

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.robolectric.annotation.Config

@Config(qualifiers = "en-rGB-w360dp-h780dp-mdpi")
class LiftTest : Rig() {
    /** The dock's first place at this moment, the next, and so on. */
    private fun frames(many: Int) = List(many) {
        rule.mainClock.advanceTimeBy(48)
        look().let { all -> IntArray(100 * 110).also { all.getPixels(it, 0, 100, 0, all.height - 150, 100, 110) } }.contentHashCode()
    }

    @Test
    fun `a held icon wobbles until it is let go`() {
        start()
        // Nothing that goes on for ever moves while the clock runs by itself.
        rule.mainClock.autoAdvance = false
        find("Browser").performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(6000)
        assertNotEquals("while it is held", 1, frames(5).distinct().size)
        find("Browser").performTouchInput { up() }
        rule.mainClock.advanceTimeBy(6000)
        assertNotEquals("while its menu is open", 1, frames(5).distinct().size)
        rule.onRoot().performTouchInput { click(Offset(centerX, 60f)) }
        rule.mainClock.advanceTimeBy(3000)
        assertEquals("once it is let go", 1, frames(5).distinct().size)
    }
}
