package app.cautley

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun `it goes behind what a photo of your own shows, be it a thing or only the ground`() {
        start()
        edit()
        for (wall in listOf(Wall.Horse, Wall.Redwoods, Wall.Dune, Wall.Cities)) {
            val photo = File(app.cacheDir, "${wall.name}.jpg")
            photo.outputStream().use { wall.paint(app, false, 720, 1560).first.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            val before = pictures.day
            tap("Wallpaper")
            pick(photo)
            wait { pictures.day !== before && pictures.day?.search == Search.Found }
            tap("Clock")
            tap("Fill")
            changes()
            changes()
        }
    }

    @Test
    fun `it goes behind them whatever the clock looks like`() {
        start()
        fun all() = look().run { IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) } }
        val none = mutableListOf<String>()
        for (wall in Wall.entries.filter { it.shaped && it.photo != 0 }) {
            hang(wall)
            for (face in Face.entries - Face.Corner) {
                choices.behind = false
                choices.face = face
                settle()
                val before = all()
                choices.behind = true
                runCatching { rule.waitUntil(10_000) { settle(); differ(before, all()) > 100 } }.onFailure { none += "${wall.name} ${face.name}" }
            }
        }
        // There is only the night around it.
        assertEquals(listOf("Moon Line"), none)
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
        val plain = clock()
        choices.behind = true
        wait { differ(plain, clock()) > 100 }
        val first = clock()
        choices.behind = false
        hang(Wall.Horse)
        val before = clock()
        choices.behind = true
        wait { differ(before, clock()) > 100 }
        hang(Wall.Redwoods)
        wait { clock().contentEquals(first) }
    }

    @Test
    fun `a look brings its own photo, even if an older one wrote down what is in it`() {
        start()
        choices.behind = true
        val photo = File(app.cacheDir, "photo.jpg")
        photo.outputStream().use { Wall.Dune.paint(app, false, 1080, 2340).first.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        runBlocking { pictures.choose(Uri.fromFile(photo), false, 1080, 2340) }
        wait { pictures.day!!.search == Search.Found }
        val near = pictures.day!!.near!!.shape
        val look = File(app.cacheDir, "look").apply { mkdirs() }
        runBlocking { pictures.save(look) }
        for (old in listOf(null, "", "0.1 0.2 0.8 0.9\nPNG")) {
            if (old != null) File(look, "day.subject").writeText(old)
            hang(Wall.Horse)
            wait { pictures.day!!.search == Search.Found }
            assertNotNull(pictures.day!!.subject)
            runBlocking { pictures.wear(look) }
            wait { pictures.day!!.search == Search.Found }
            // Not the horse.
            assertNull(pictures.day!!.subject)
            assertTrue(near.sameAs(pictures.day!!.near!!.shape))
        }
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
        hang(Wall.Dusk)
        choices.face = Face.Line
        grey("No clear subject in this photo")
        // A ball as wide as the screen.
        val ball = File(app.cacheDir, "ball.png")
        createBitmap(720, 1560).apply { eraseColor(Color.LTGRAY); Canvas(this).drawCircle(360f, 1120f, 440f, Paint().apply { color = Color.BLACK }) }.compress(Bitmap.CompressFormat.PNG, 100, ball.outputStream())
        val before = pictures.day
        tap("Wallpaper")
        pick(ball)
        wait { pictures.day !== before }
        tap("Clock")
        choices.face = Face.Dial
        tap("Fill")
        grey("The subject would hide the clock")
        hang(Wall.Horse)
        choices.face = Face.Stacked
        wait { find("Behind the subject").fetchSemanticsNode().config.run { getOrNull(SemanticsProperties.StateDescription) == null && this[SemanticsProperties.Selected] } }
    }
}
