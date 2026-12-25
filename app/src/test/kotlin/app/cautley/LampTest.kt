package app.cautley

import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.PowerManager
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.graphics.createBitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** After dark the clock lights up what stands in front of it. */
@Config(qualifiers = "en-rGB-w360dp-h780dp-mdpi")
class LampTest : Hourly() {
    private fun begins(wall: Wall) {
        choices.hourly = false
        choices.events = false
        choices.alarm = false
        choices.behind = true
        start()
        hang(wall)
        out()
    }

    private fun out() {
        rule.waitUntil(60_000) { settle(); pictures.day?.front != null }
        // How the photo leans is found out elsewhere.
        repeat(5) { Thread.sleep(40); settle() }
    }

    private fun lamp(on: Boolean) = rule.runOnUiThread { choices.lamp = on }.also { out() }
    private fun bright(all: IntArray, of: Iterable<Int>) = of.map { Color.luminance(all[it]).toDouble() }.average()

    /** Every pixel above the dock that is all in front of the clock, or all behind it. */
    private fun part(front: Boolean): List<Int> {
        val mask = createBitmap(360, 780)
        Canvas(mask).drawBitmap(pictures.day!!.front!!.shape, null, Size(360f, 780f).under(pictures.day!!.sharp!!.asAndroidBitmap()), Paint(Paint.FILTER_BITMAP_FLAG))
        val much = IntArray(360 * 780).also { mask.getPixels(it, 0, 360, 0, 0, 360, 780) }.map { it ushr 24 }
        return (360 * 265 until 360 * 584).filter { at -> listOf(-1, 0, 1, -360, 360).all { much[at + it] == if (front) 255 else 0 } }
    }

    @Test
    fun `by day the photo is as it was, and after dark the clock shines on what is in front in its own colours`() {
        begins(Wall.Horse)
        says(13, 0)
        val day = seen()
        lamp(true)
        assertSame("by day", day, seen())

        lamp(false)
        says(22, 36)
        val off = seen()
        choices.tint = Tint.Plain
        lamp(true)
        val front = part(true)
        val sky = 0 until 360 * 100
        val plain = seen()
        assertTrue("dark", bright(plain, sky) < bright(off, sky) * .5)
        choices.tint = Tint.Four
        settle()
        val four = seen()
        val lit = front.count { plain[it] != four[it] }
        assertTrue("$lit of ${front.size} change with the colour", lit > front.size / 2)
        assertEquals("away from the clock", 0, sky.count { plain[it] != four[it] })
    }

    @Test
    fun `on a light photo the clock turns light after dark`() {
        begins(Wall.Longhorn)
        lamp(true)
        says(13, 0)
        settle()
        choices.tint = Tint.Plain
        choices.face = Face.Stacked
        settle()
        val dark = seen().let { all -> part(false).minOf { Color.luminance(all[it]) } }
        assertTrue("$dark", dark < .02f)
        says(24, 0)
        settle()
        val light = seen().let { all -> part(false).maxOf { Color.luminance(all[it]) } }
        assertTrue("$light", light > .8f)
    }

    @Test
    fun `whoever switches it on by day sees one evening go by`() {
        begins(Wall.Horse)
        choices.behind = false
        settle()
        val sky = 0 until 360 * 60
        val before = bright(seen(), sky)
        edit()
        tap("Fill")
        rule.waitUntil(60_000) { settle(); pictures.day?.near != null }
        val day = bright(seen(), sky)
        rule.mainClock.autoAdvance = false
        choose("Light up the subject")
        assertTrue(choices.lamp && choices.behind)
        val seen = List(60) { Thread.sleep(20); pass(160); bright(seen(), sky) }
        assertTrue("$day, ${seen.min()}", seen.min() < day * .4)
        assertEquals(day, seen.last(), day * .05)
        rule.mainClock.autoAdvance = true
        choose("Light up the subject")
        assertFalse(choices.lamp)
        assertTrue(choices.behind)
    }

    @Test
    fun `not to save the battery, and not without anything in front`() {
        begins(Wall.Horse)
        says(22, 36)
        settle()
        val off = seen()
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(true)
        app.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        lamp(true)
        assertSame("saving", off, seen())
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(false)
        app.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        out()
        assertTrue(differ(off, seen()) > 1000)
        choices.behind = false
        settle()
        val plain = seen()
        lamp(false)
        assertSame("nothing in front", plain, seen())
    }

    @Test
    fun `the light goes by the sun`() {
        assertEquals(Light(), light(1f))
        val all = (-20..20).map { light(it / 20f) }
        all.zipWithNext { one, next -> assertTrue(one.lamp >= next.lamp && one.far.blue <= next.far.blue + .1f) }
        assertEquals(1f, all.first().lamp)
        // Red while it sets.
        light(0f).far.run { assertTrue(red > green && green > blue * .99f) }
        assertEquals(0f, high(true, 0f), .001f)
        assertEquals(1f, high(true, .5f), .001f)
        assertEquals(-1f, high(false, .5f), .001f)
    }
}
