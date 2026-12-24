package app.cautley

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.geometry.Size
import androidx.core.graphics.createBitmap
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class FinderTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private fun find(photo: Bitmap, name: String) = Finder(context).find(photo, File(context.filesDir, name))

    /** How much of each pixel is part of the [subject]. */
    private fun Bitmap.seen(subject: Subject): List<Int> {
        val all = createBitmap(width, height)
        Canvas(all).drawBitmap(subject.shape, null, subject.on(width.toFloat(), height.toFloat(), Size(width.toFloat(), height.toFloat())), null)
        return IntArray(width * height).also { all.getPixels(it, 0, width, 0, 0, width, height) }.map { it ushr 24 }
    }

    @Test
    fun `finds what our own wallpapers show`() {
        for (wall in listOf(Wall.Horse, Wall.Bobcat, Wall.Hatteras, Wall.Liberty)) {
            val (photo, known) = wall.paint(context, false, 540, 1170)
            val found = photo.seen(find(photo, wall.name)!!)
            val wanted = photo.seen(known!!)
            val both = found.indices.sumOf { minOf(found[it], wanted[it]) } / found.indices.sumOf { maxOf(found[it], wanted[it]) }.toFloat()
            assertTrue("${wall.name} only overlaps $both", both > .88f)
        }
    }

    @Test
    fun `finds nothing where nothing stands out`() {
        for (wall in listOf(Wall.Aurora, Wall.Cities, Wall.Dune)) assertNull(wall.name, find(wall.paint(context, false, 540, 1170).first, wall.name))
    }
}
