package app.cautley

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class FinderTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private fun photo(wall: Wall) = wall.paint(context, false, 540, 1170)
    private fun near(photo: Bitmap, name: String) = Finder(context).near(photo, File(context.filesDir, name))
    private fun Bitmap.levels() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }.map { it and 255 }

    /** The computer that made those we ship had the same network, but none of this code. */
    @Test
    fun `sees on the phone what we saw`() {
        for (wall in listOf(Wall.Hatteras, Wall.Horse, Wall.Bobcat, Wall.Ibis)) {
            val ours = wall.near(context, false, 540, 1170)
            val seen = near(photo(wall), wall.name).scale(ours.width, ours.height).levels()
            val off = ours.levels().zip(seen) { one, other -> abs(one - other) }.average()
            assertTrue("${wall.name} is $off off", off < 4)
        }
    }

    @Test
    fun `reads what it wrote down, and looks again when it cannot`() {
        val file = File(context.filesDir, "old")
        val first = near(photo(Wall.Horse), "old")
        val written = file.readBytes()
        assertTrue(first.sameAs(near(photo(Wall.Dune), "old")))
        for (old in listOf(byteArrayOf(), written.copyOf(9))) {
            file.writeBytes(old)
            assertTrue(first.sameAs(near(photo(Wall.Horse), "old")))
        }
    }

    /** How much of each row is in front, when the photo and how near it is only change from top to bottom. */
    private fun rows(near: (Int) -> Int, colour: (Int) -> Int): List<Int> {
        fun striped(of: (Int) -> Int) = createBitmap(540, 1170).also { it.setPixels(IntArray(540 * 1170) { i -> of(i / 540) }, 0, 540, 0, 0, 540, 1170) }
        val shape = Finder(context).front(striped(colour), striped { near(it) * 0x10101 or (255 shl 24) }, 100)
        return List(shape.height) { shape.getPixel(shape.width / 2, it) ushr 24 }
    }

    @Test
    fun `what is in front is solid, with a clear edge, even where nothing ends`() {
        // Even a small step, with ground that comes nearer above and below it.
        val edge = rows({ 84 + it / 60 + if (it < 585) 0 else 14 }) { if (it < 585) Color.BLUE else Color.GREEN }
        val ground = rows({ it * 200 / 1170 }) { Color.GRAY }
        for (rows in listOf(edge, ground)) assertTrue("$rows", rows.count { it in 1..254 } < 4 && rows.first() == 0 && rows.last() == 255 && rows == rows.sorted())
    }

    @Test
    fun `only blurs what is further, and nothing nearer bleeds into it`() {
        val photo = photo(Wall.Horse)
        val near = Wall.Horse.near(context, false, 540, 1170)
        val far = Finder(context).far(photo, near, 128, 3)
        val levels = near.scale(far.width, far.height).levels()
        val clear = IntArray(far.width * far.height).also { far.getPixels(it, 0, far.width, 0, 0, far.width, far.height) }.map { it ushr 24 }
        fun mean(of: (Int) -> Boolean) = clear.filterIndexed { i, _ -> of(levels[i]) }.average()
        assertTrue(mean { it < 60 } > 240)
        assertTrue(mean { it > 150 } < 10)
    }
}
