package app.cautley

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.core.graphics.createBitmap
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@Config(qualifiers = "en-rGB-w360dp-h780dp-mdpi")
class BehindTest : Rig() {
    private fun wait(until: () -> Boolean) = rule.waitUntil(120_000) { settle(); until() }
    private fun says(what: String) = wait { rule.onAllNodes(hasText(what)).fetchSemanticsNodes().isNotEmpty() }

    /** Taps it, and waits for the clock to look different. */
    private fun changes() {
        val before = clock()
        choose("Behind the subject")
        wait { differ(before, clock()) > 100 }
    }

    /** Picks a photo the way a person does. */
    private fun pick(file: File) {
        choose("Your own photo")
        val asked = shadowOf(rule.activity).nextStartedActivityForResult.intent
        rule.runOnUiThread { shadowOf(rule.activity).receiveResult(asked, Activity.RESULT_OK, Intent().setData(Uri.fromFile(file))) }
    }

    @Test
    fun `the clock goes behind what our own wallpapers show, and comes back`() {
        start()
        edit()
        tap("Fill")
        for (wall in Wall.entries.filter { it.shaped }) {
            hang(wall)
            changes()
            changes()
        }
    }

    @Test
    fun `it goes behind what a photo of your own shows`() {
        start()
        edit()
        val photo = File(app.cacheDir, "horse.jpg")
        photo.outputStream().use { Wall.Horse.paint(app, false, 720, 1560).first.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        tap("Wallpaper")
        pick(photo)
        wait { pictures.day?.search == Search.Found }
        tap("Clock")
        tap("Fill")
        changes()
    }

    @Test
    fun `nothing of the clock is to be seen through the subject`() {
        start()
        hang(Wall.Horse)
        val shape = pictures.day!!.subject!!
        val mask = createBitmap(360, 780, Bitmap.Config.ALPHA_8)
        val area = shape.on(360f, 780f, pictures.day!!.sharp!!.run { Size(width.toFloat(), height.toFloat()) })
        Canvas(mask).drawBitmap(shape.shape, null, area, Paint(Paint.FILTER_BITMAP_FLAG))
        // Its edge is soft, so not all the way to there.
        val subject = (361 until 360 * 585).filter { at -> listOf(-1, 0, 1, -360, 360).all { mask.getColor((at + it) % 360, (at + it) / 360).alpha() == 1f } }
        /** How much of the subject changes with the colour of the clock. */
        fun seen(): Int {
            val (one, other) = listOf(Tint.Plain, Tint.Four).map { choices.tint = it; settle(); clock() }
            return subject.count { one[it] != other[it] }
        }
        for (fill in Fill.entries) {
            choices.fill = fill
            choices.behind = false
            if (fill != Fill.Window) wait { seen() > 1000 }
            choices.behind = true
            wait { seen() == 0 }
        }
    }

    @Test
    fun `it does not matter which photo was there before`() {
        start()
        choices.fill = Fill.Glass
        hang(Wall.Redwoods)
        choices.behind = true
        settle()
        val first = clock()
        choices.behind = false
        hang(Wall.Horse)
        val before = clock()
        choices.behind = true
        wait { differ(before, clock()) > 100 }
        hang(Wall.Redwoods)
        wait { clock().contentEquals(first) }
    }

    /** It is grey, and a tap says why. */
    private fun grey(why: String) {
        wait { find("Behind the subject").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription) == why }
        choose("Behind the subject")
        says(why)
    }

    @Test
    fun `it says why there is nothing to see`() {
        start()
        edit()
        tap("Fill")
        grey("Choose a wallpaper first")
        val broken = File(app.cacheDir, "broken.jpg").apply { writeText("This is no photo") }
        pick(broken)
        says("This photo can’t be opened")
        // Those that come with a subject turn it on by themselves.
        assertTrue(choices.behind)
        choices.behind = false
        choose(Wall.Moon.says)
        wait { choices.behind }
        tap("Clock")
        choices.face = Face.Corner
        tap("Fill")
        grey("The subject is not near the clock")
        hang(Wall.Redwoods)
        grey("No clear subject in this photo")
        hang(Wall.Sierra)
        choices.face = Face.Line
        grey("The subject would hide the clock")
        hang(Wall.Horse)
        choices.face = Face.Stacked
        wait { find("Behind the subject").fetchSemanticsNode().config.run { getOrNull(SemanticsProperties.StateDescription) == null && this[SemanticsProperties.Selected] } }
    }
}
