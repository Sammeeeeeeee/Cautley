package app.cautley

import android.graphics.Bitmap
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.hypot

@Config(qualifiers = "en-rGB-w360dp-h780dp-mdpi")
class WallsTest : Rig() {
    @Test
    fun `every wallpaper hangs when it is tapped`() {
        start()
        edit()
        tap("Wallpaper")
        val seen = mutableMapOf<Wall, IntArray>()
        for (kind in Style.entries) {
            rule.onNode(hasText(kind.name)).performScrollTo().performClick()
            settle()
            for (wall in Wall.entries.filter { it.kind == kind }) {
                val before = pictures.day
                find(wall.says).performScrollTo().performClick()
                rule.waitUntil(20_000) { settle(); pictures.day !== before }
                settle()
                seen[wall] = look().small()
                assertEquals(wall, pictures.wall(false))
                assertEquals(wall.says, 360 to 780, pictures.day!!.sharp!!.run { width to height })
                assertEquals(wall.says, wall.shaped, pictures.day!!.subject != null)
            }
        }
        assertEquals(Wall.entries.size, seen.size)
        for ((one, a) in seen) for ((other, b) in seen) if (one < other) assertTrue("$one and $other", a.indices.count { abs((a[it] and 255) - (b[it] and 255)) > 12 } > 60)
    }

    @Test
    fun `each has a colour of its own and another that is clearly not the same`() {
        start()
        for (dark in listOf(false, true)) for (wall in Wall.entries) {
            hang(wall, dark)
            val home = choices.colours(app, pictures.of(dark), dark, Tint.Two).home
            val (one, other) = listOf(0, 2).map { home.ink(it).convert(ColorSpaces.Oklab) }
            assertTrue("$wall", hypot(hypot(one.green - other.green, one.blue - other.blue), one.red - other.red) > .1f)
        }
    }

    /** What stands above the dock, as few pixels. */
    private fun Bitmap.small() = IntArray(36 * 48).also { Bitmap.createScaledBitmap(this, 36, 78, true).getPixels(it, 0, 36, 0, 0, 36, 48) }
}
