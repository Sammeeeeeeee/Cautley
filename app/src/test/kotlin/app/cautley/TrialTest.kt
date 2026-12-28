package app.cautley

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.File

/** Only the tick keeps a wallpaper, and the one before it can be hung again. */
@Config(qualifiers = "en-rGB-w360dp-h780dp-mdpi")
class TrialTest : Rig() {
    private fun wait(until: () -> Boolean) = rule.waitUntil(60_000) { settle(); until() }
    private fun file(name: String) = File(app.filesDir, name)
    private fun tab(name: String) {
        rule.onNode(hasText(name)).performScrollTo().performClick()
        settle()
    }
    private fun walls() {
        edit()
        tap("Wallpaper")
    }
    private fun tries(wall: Wall) {
        tab(wall.kind.name)
        choose(wall.says)
        wait { pictures.wall(false) == wall }
    }
    private fun tick() {
        tap("Done")
        shut()
    }
    private fun shut() = wait { rule.mainClock.advanceTimeBy(500); rule.onAllNodes(hasText("Subjects")).fetchSemanticsNodes().isEmpty() }
    private fun photo(wall: Wall) = File(app.cacheDir, "${wall.name}.jpg").apply { outputStream().use { wall.paint(app, false, 360, 780).compress(Bitmap.CompressFormat.JPEG, 90, it) } }
    private fun leftovers() = app.filesDir.list()!!.filter { it.matches(Regex(".*\\.\\d+\\..*")) }
    private fun earlier() = pictures.past.map { it.wall ?: "photo" }

    /** All the ways out but the tick. */
    private val ways = mapOf<String, () -> Unit>(
        "a tap outside" to { tap("Close") },
        "going back" to { rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() } },
        "the home gesture" to { rule.runOnUiThread { ReflectionHelpers.callInstanceMethod<Unit>(rule.activity, "onNewIntent", ReflectionHelpers.ClassParameter.from(Intent::class.java, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))) } },
        "another app" to {
            rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        },
    )

    @Test
    fun `without the tick all is as it was`() {
        start()
        hang(Wall.Silk)
        choices.hides = .8f
        choices.behind = false
        val was = listOf("day.jpg", "late.jpg").associateWith { file(it).readBytes() }
        for ((way, leave) in ways) {
            walls()
            tries(Wall.Dune)
            tries(Wall.Horse)
            assertTrue(way, choices.behind)
            leave()
            wait { pictures.wall(false) == Wall.Silk && !choices.behind }
            shut()
            assertEquals(way, .8f, choices.hides)
            for ((name, bytes) in was) assertArrayEquals("$way $name", bytes, file(name).readBytes())
            assertTrue(way, pictures.of(false) === pictures.day)
            assertEquals(way, emptyList<String>(), leftovers())
            assertEquals(way, emptyList<Any>(), earlier())
        }
    }

    @Test
    fun `the tick keeps it, for good`() {
        start()
        hang(Wall.Silk)
        choices.hides = .8f
        choices.behind = false
        walls()
        tries(Wall.Horse)
        // The clock can be changed to suit it first.
        tap("Clock")
        assertEquals(Wall.Horse, pictures.wall(false))
        tick()
        assertEquals(Wall.Horse, pictures.wall(false))
        restart()
        wait { pictures.day != null }
        assertEquals(Wall.Horse, pictures.wall(false))
        assertTrue(choices.behind)
        assertEquals(.5f, choices.hides)
        assertFalse("the dark one of the last", file("late.jpg").exists())
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test
    fun `whoever taps the tick at once gets what they tapped, even if they leave`() {
        start()
        hang(Wall.Silk)
        walls()
        tab("Subjects")
        find(Wall.Horse.says).performScrollTo().performClick()
        find("Done").performClick()
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        wait { pictures.day != null && pictures.wall(false) == Wall.Horse && file("late.jpg").exists().not() }
        shut()
        assertEquals(Wall.Horse, pictures.wall(false))
        assertTrue(choices.behind)
    }

    @Test
    fun `what was only tried is gone after a restart, and the phone never gets it`() {
        start()
        hang(Wall.Silk)
        choices.behind = false
        walls()
        tries(Wall.Horse)
        done { pictures.share(false) }
        assertEquals("day.jpg${file("day.jpg").lastModified()}", app.getSharedPreferences("home", 0).getString("shared", null))
        assertTrue(leftovers().isNotEmpty())
        restart()
        wait { pictures.day != null }
        assertEquals(Wall.Silk, pictures.wall(false))
        assertFalse(choices.behind)
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test
    fun `a photo of your own waits for the tick too, wherever the editor went meanwhile`() {
        start()
        hang(Wall.Silk)
        for (gone in listOf(false, true)) {
            walls()
            choose("Your own photo")
            val asked = shadowOf(rule.activity).nextStartedActivityForResult.intent
            if (gone) {
                tap("Close")
                shut()
            }
            rule.runOnUiThread { shadowOf(rule.activity).receiveResult(asked, Activity.RESULT_OK, Intent().setData(Uri.fromFile(photo(Wall.Fuji)))) }
            wait { pictures.of(false) !== pictures.day }
            assertNull(pictures.wall(false))
            rule.mainClock.advanceTimeBy(1000)
            settle()
            find("Done").assertExists()
            if (gone) tick() else tap("Close")
            shut()
            wait { pictures.of(false) === pictures.day }
            assertEquals(if (gone) null else Wall.Silk, pictures.wall(false))
        }
    }

    @Test
    fun `those that hung before are there to hang again, the last one first`() {
        start()
        walls()
        rule.onNode(hasText("Earlier")).assertDoesNotExist()
        tap("Close")
        shut()
        done { pictures.choose(Uri.fromFile(photo(Wall.Fuji)), false, 360, 780) }
        val bytes = file("day.jpg").readBytes()
        for (wall in listOf(Wall.Dune, Wall.Silk, Wall.Dune, Wall.Moon)) hang(wall)
        assertEquals("each is there once, and not what hangs", listOf(Wall.Dune, Wall.Silk, "photo"), earlier())
        restart()
        wait { pictures.past.size == 3 }

        walls()
        tab("Earlier")
        shot("earlier")
        val photo = pictures.past.last()
        rule.onNode(hasContentDescription("Photo, ", substring = true)).performScrollTo().performClick()
        wait { pictures.tries(photo) }
        assertEquals("only tried", 3, pictures.past.size)
        tick()
        assertArrayEquals("not one bit is lost", bytes, file("day.jpg").readBytes())
        assertEquals(listOf(Wall.Moon, Wall.Dune, Wall.Silk), earlier())

        // One of ours comes back as one of ours, with what it is in the dark.
        walls()
        tab("Earlier")
        choose("${Wall.Silk.says}, ${Wall.Silk.by}")
        wait { pictures.wall(false) == Wall.Silk }
        tick()
        assertTrue(file("late.jpg").exists())
        assertEquals(listOf("photo", Wall.Moon, Wall.Dune), earlier())
    }

    @Test
    fun `a look and dark mode put away what they replace, and there is an end to it`() {
        start()
        hang(Wall.Fuji)
        val looks = app.cautley.looks
        assertTrue(done { looks.save(null) })
        hang(Wall.Dune)
        done { looks.wear(looks.all.single()) }
        assertEquals(listOf(Wall.Dune), earlier())
        hang(Wall.Moon, dark = true)
        done { pictures.remove(true) }
        assertNull(pictures.night)
        assertEquals(listOf(Wall.Moon, Wall.Dune), earlier())
        for (i in 0..Past.MOST) done {
            pictures.choose(Uri.fromFile(File(app.cacheDir, "$i.png").apply { outputStream().use { Bitmap.createBitmap(36, 78, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF000000.toInt() + i * 0x060402) }.compress(Bitmap.CompressFormat.PNG, 100, it) } }), false, 36, 78)
        }
        assertEquals(List(Past.MOST) { "photo" }, earlier())
        assertEquals(Past.MOST, file("earlier").list()!!.size)
    }
}
