package app.cautley

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.core.graphics.createBitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.roundToInt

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

    /** Every pixel between the dock and the words over the clock that is all in front, and all around it too: its edge is soft. */
    private fun front(): List<Int> {
        val mask = createBitmap(360, 780)
        Canvas(mask).drawBitmap(pictures.day!!.front!!.shape, null, Size(360f, 780f).under(pictures.day!!.sharp!!.asAndroidBitmap()), Paint(Paint.FILTER_BITMAP_FLAG))
        val full = IntArray(360 * 780).also { mask.getPixels(it, 0, 360, 0, 0, 360, 780) }.map { it ushr 24 == 255 }
        return (360 * 265 until 360 * 584).filter { at -> listOf(-1, 0, 1, -360, 360).all { full[at + it] } }
    }

    /** Those that show something that stands out. */
    private val shown = Wall.entries.filter { it.kind == Style.Subjects } + Wall.Sierra + Wall.Dune

    @Test
    fun `the clock goes behind what our own wallpapers show, and comes back`() {
        start()
        edit()
        tap("Fill")
        for (wall in shown + Wall.Dunes + Wall.Sun) {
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
            photo.outputStream().use { wall.paint(app, false, 720, 1560).compress(Bitmap.CompressFormat.JPEG, 90, it) }
            val before = pictures.of(false)
            tap("Wallpaper")
            pick(photo)
            wait { pictures.of(false) !== before && pictures.of(false)?.near != null }
            tap("Clock")
            tap("Fill")
            changes()
            changes()
        }
        // What was found out while it was only tried is not looked for again.
        tap("Done")
        val near = File(app.filesDir, "day.near")
        wait { near.exists() && app.getSharedPreferences("home", 0).getString(near.name, null) == "${File(app.filesDir, "day.jpg").lastModified()}" }
    }

    @Test
    fun `it goes behind them whatever the clock looks like`() {
        start()
        fun all() = look().run { IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) } }
        val none = mutableListOf<String>()
        for (wall in shown) {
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
        // All four figures go behind this one.
        hang(Wall.Saguaro)
        /** How much of this changes with the colour of the clock. */
        fun seen(subject: Iterable<Int>): Int {
            val (one, other) = listOf(Tint.Plain, Tint.Four).map { choices.tint = it; settle(); clock() }
            return subject.count { one[it] != other[it] }
        }
        for (fill in Fill.entries) {
            choices.fill = fill
            choices.behind = false
            if (fill != Fill.Window) wait { seen(0 until 360 * 585) > 1000 }
            choices.behind = true
            wait { pictures.day!!.front != null && front().let { it.size > 1000 && seen(it) == 0 } }
        }
    }

    @Test
    fun `no figure is all but lost while the one beside it is all there`() {
        start()
        /** Something that hides the first figure, most of the next, and the upper half of those below. */
        fun box(colour: Int, around: Int) = createBitmap(360, 780).also {
            Canvas(it).run {
                drawColor(around)
                val paint = Paint().apply { color = colour }
                drawRect(0f, 268f, 176f, 540f, paint)
                drawRect(176f, 296f, 360f, 540f, paint)
            }
        }
        val photo = File(app.cacheDir, "box.png")
        photo.outputStream().use { box(Color.BLUE, Color.LTGRAY).compress(Bitmap.CompressFormat.PNG, 100, it) }
        done { pictures.choose(Uri.fromFile(photo), false, 1080, 2340) }
        choices.face = Face.Stacked
        /** How many pixels of each figure change with the colour of the clock. */
        fun seen(): List<Int> {
            val (one, other) = listOf(Tint.Plain, Tint.Four).map { choices.tint = it; settle(); clock() }
            val ink = one.indices.filter { one[it] != other[it] && it / 360 > 260 }
            return List(4) { n -> ink.count { it % 360 / 180 == n % 2 && (it / 360 > 485) == n > 1 } }
        }
        choices.behind = false
        val whole = seen()
        pictures.day!!.near = box(Color.WHITE, Color.BLACK)
        choices.behind = true
        wait { pictures.day!!.front != null }
        rule.mainClock.advanceTimeBy(1000)
        val left = seen().zip(whole) { now, all -> now / all.toFloat() }
        assertTrue("$left", left.take(2).all { it > .98f } && left.drop(2).all { it in .1f..<.8f })
    }

    @Test
    fun `the clock is there or it is not, but never half`() {
        start()
        for (wall in shown + Wall.Sun + Wall.Dunes) {
            hang(wall)
            choices.behind = true
            wait { pictures.day!!.front != null }
            val shape = pictures.day!!.front!!.shape
            val much = IntArray(shape.width * shape.height).also { shape.getPixels(it, 0, shape.width, 0, 0, shape.width, shape.height) }.map { it ushr 24 }
            assertTrue("$wall", much.count { it in 13..242 } < much.size / 50 && much.count { it == 255 } > much.size / 50)
            // All of the sun is in front, even where it fades into the sky.
            if (wall == Wall.Sun) assertEquals(listOf(0, 255, 255, 0), listOf(.29f, .32f, .6f, .63f).map { much[(it * shape.height).roundToInt() * shape.width + shape.width / 2] })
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
        photo.outputStream().use { Wall.Dune.paint(app, false, 1080, 2340).compress(Bitmap.CompressFormat.JPEG, 90, it) }
        done { pictures.choose(Uri.fromFile(photo), false, 1080, 2340) }
        wait { pictures.day!!.near != null }
        val near = pictures.day!!.near!!
        val look = File(app.cacheDir, "look").apply { mkdirs() }
        done { pictures.save(look) }
        for (old in listOf(null, "", "0.1 0.2 0.8 0.9\nPNG")) {
            if (old != null) File(look, "day.near").writeText(old)
            hang(Wall.Horse)
            wait { pictures.day!!.near != null }
            assertFalse(near.sameAs(pictures.day!!.near!!))
            done { pictures.wear(look) }
            wait { pictures.day!!.near != null }
            // Not the horse.
            assertTrue(near.sameAs(pictures.day!!.near!!))
        }
    }

    /** How many places there are to choose from, and which it is at. */
    private fun dial(says: String) = find(says).fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].let { it.steps + 2 to (it.current * (it.steps + 1)).roundToInt() }
    private fun slide(says: String, to: Float) {
        find(says).performSemanticsAction(SemanticsActions.SetProgress) { it(to) }
        settle()
    }

    @Test
    fun `its place in the photo can be chosen, and each looks different`() {
        start()
        hang(Wall.Saguaro)
        edit()
        tap("Fill")
        assertTrue(rule.onAllNodes(hasContentDescription("Depth")).fetchSemanticsNodes().isEmpty())
        changes()
        val (all, usual) = dial("Depth")
        assertTrue("$all", all in 3..9 && usual in 1..<all)
        var last: Pair<Int, IntArray>? = null
        for (i in 0 until all) {
            val before = pictures.day!!.front!!.than
            slide("Depth", i / (all - 1f))
            wait { dial("Depth").second == i && pictures.day!!.front!!.than != before }
            rule.mainClock.advanceTimeBy(1000)
            val (than, seen) = pictures.day!!.front!!.than to clock()
            last?.let { (before, old) ->
                assertTrue("The clock goes back from $before to $than", than < before)
                assertTrue("$i looks like ${i - 1}", differ(old, seen) > 100)
            }
            last = than to seen
        }
        slide("Blur", 1f)
        assertEquals(BLURS, choices.blur)
        // A finger does the same.
        find("Depth").performTouchInput { swipe(centerRight, centerLeft) }
        wait { dial("Depth").second == 0 }
        // What was chosen for one photo says nothing about the next.
        tap("Wallpaper")
        choose(Wall.Horse.says)
        wait { pictures.wall(false) == Wall.Horse && choices.hides == .5f }
        tap("Clock")
        tap("Fill")
        wait { choices.behind && rule.onAllNodes(hasContentDescription("Blur")).fetchSemanticsNodes().isNotEmpty() }
        choose("Behind the subject")
        wait { rule.onAllNodes(hasContentDescription("Blur")).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun `what is behind the clock is blurred, and what is in front is not`() {
        start()
        hang(Wall.Saguaro)
        choices.behind = true
        wait { pictures.day!!.front != null }
        rule.mainClock.advanceTimeBy(1000)
        val sharp = clock()
        val front = front()
        choices.blur = BLURS
        wait { pictures.day!!.front!!.far != null }
        rule.mainClock.advanceTimeBy(1000)
        val soft = clock()
        assertTrue(front.size > 1000)
        assertEquals(0, front.count { sharp[it] != soft[it] })
        assertTrue(differ(sharp, soft) > 500)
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
        grey("Try another layout for this photo")
        hang(Wall.Dusk)
        choices.face = Face.Line
        grey("No clear subject in this photo")
        // A lack of memory passes. The next time somebody comes here, it looks again.
        assertEquals(Depth.NO_ROOM, Depth.why(IllegalStateException(OutOfMemoryError())))
        assertEquals(Depth.NO_SUBJECT, Depth.why(IllegalStateException()))
        hang(Wall.Horse)
        wait { pictures.day!!.near != null }
        tap("Done")
        rule.mainClock.advanceTimeBy(1000)
        settle()
        pictures.day!!.run { near = null; lost = Depth.NO_ROOM }
        settle()
        assertEquals(Depth.NO_ROOM, pictures.day!!.lost)
        edit()
        wait { pictures.day!!.run { near != null && lost == null } }
        tap("Fill")
        choices.face = Face.Stacked
        wait { find("Behind the subject").fetchSemanticsNode().config.run { getOrNull(SemanticsProperties.StateDescription) == null && this[SemanticsProperties.Selected] } }
    }
}
