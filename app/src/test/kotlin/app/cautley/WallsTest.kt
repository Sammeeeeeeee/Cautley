package app.cautley

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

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
                rule.waitUntil(60_000) { settle(); pictures.day !== before }
                settle()
                seen[wall] = look().small()
                assertEquals(wall, pictures.wall(false))
                assertEquals(wall.says, 360 to 780, pictures.day!!.sharp!!.run { width to height })
                if (wall.shaped) assertNotNull(wall.says, pictures.day!!.subject)
            }
        }
        assertEquals(Wall.entries.size, seen.size)
        for ((one, a) in seen) for ((other, b) in seen) if (one < other) assertTrue("$one and $other", a.indices.count { abs((a[it] and 255) - (b[it] and 255)) > 12 } > 60)
    }

    @Test
    fun `every photo is in 4K`() = assertEquals(emptyList<Wall>(), Wall.entries.filter { wall ->
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        wall.photo != 0 && run { BitmapFactory.decodeResource(app.resources, wall.photo, size); size.outHeight < 3840 }
    })

    @Test
    fun `each has a colour of its own and another that is clearly not the same, and the smallest clock can be read on it`() {
        start()
        choices.face = Face.Corner
        for (dark in listOf(false, true)) for (wall in Wall.entries) {
            hang(wall, dark)
            val home = choices.colours(app, pictures.of(dark), dark, Tint.Two).home
            assertTrue("$wall", far(home.ink(0), home.ink(2)) > .1f)
            // Only the one for the day is to be seen.
            if (!dark) clear().let { assertTrue("$wall $it", it > 1.6f) }
        }
    }

    @Test
    fun `two colours can be told apart whatever a photo of your own shows`() {
        for (dark in listOf(false, true)) for (hue in 0 until 360 step 10) for (next in 0 until 360 step 10) {
            val first = oklch(.6f, .15f, hue.toFloat())
            val second = second(first, listOf(oklch(.6f, .15f, next.toFloat())), dark)
            assertTrue("$hue and $next", far(palette(first, dark, true).ink, palette(second, dark, true).ink) > .1f)
        }
    }

    private fun far(one: Color, other: Color): Float {
        val a = one.convert(ColorSpaces.Oklab)
        val b = other.convert(ColorSpaces.Oklab)
        return hypot(hypot(a.green - b.green, a.blue - b.blue), a.red - b.red)
    }

    /** How well the clock in the corner stands out from the fifth around it that is worst for it. */
    private fun clear(): Float {
        val ink = choices.colours(app, pictures.day, false, choices.tint).high.ink
        val light = ink.luminance() + .05f
        val around = look().run { IntArray(170 * 50).also { getPixels(it, 0, 170, 24, 52, 170, 50) } }.map(::Color)
            .filter { hypot(hypot(it.red - ink.red, it.green - ink.green), it.blue - ink.blue) > .2f }
        return around.map { it.luminance() + .05f }.map { max(it, light) / min(it, light) }.sorted()[around.size / 5]
    }

    /** What stands above the dock, as few pixels. */
    private fun Bitmap.small() = IntArray(36 * 48).also { Bitmap.createScaledBitmap(this, 36, 78, true).getPixels(it, 0, 36, 0, 0, 36, 48) }
}
