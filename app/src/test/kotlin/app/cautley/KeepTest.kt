package app.cautley

import android.graphics.Bitmap
import android.net.Uri
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/** When the phone is full, what was there stays. */
@Config(qualifiers = "en-rGB-w360dp-h780dp-mdpi")
class KeepTest : Rig() {
    private fun file(name: String) = File(app.filesDir, name)

    /** Whatever is written here now finds no room. */
    private fun full(file: File) = file.apply { Files.createSymbolicLink(toPath(), Path.of("/dev/full")) }
    private fun photo(wall: Wall) = File(app.cacheDir, "photo.jpg").apply { outputStream().use { wall.paint(app, false, 360, 780).compress(Bitmap.CompressFormat.JPEG, 90, it) } }
    private fun choose(wall: Wall) = done { pictures.choose(Uri.fromFile(photo(wall)), false, 360, 780) }

    @Test
    fun `a wallpaper there is no room for changes nothing`() {
        start()
        hang(Wall.Silk)
        val was = listOf("day.jpg", "late.jpg").associateWith { file(it).readBytes() }
        fun same() {
            for ((name, bytes) in was) assertArrayEquals(name, bytes, file(name).readBytes())
            assertEquals(Wall.Silk, pictures.wall(false))
            assertEquals(emptyList<String>(), app.filesDir.list()!!.filter { it.endsWith(".new") })
        }
        full(file("day.jpg.new"))
        assertFalse(choose(Wall.Horse))
        same()
        // The second of two that belong together.
        full(file("late.jpg.new"))
        assertFalse(done { pictures.choose(Wall.Lines, false, 360, 780) })
        same()
        restart()
        rule.waitUntil(20_000) { settle(); pictures.day != null }
        same()
        assertTrue(choose(Wall.Horse))
        assertEquals(null, pictures.wall(false))
        assertFalse(file("late.jpg").exists())
    }

    @Test
    fun `a look there is no room for changes nothing`() {
        start()
        hang(Wall.Fuji)
        val was = file("day.jpg").readBytes()
        val looks = app.cautley.looks
        assertTrue(done { looks.save(null) })
        val look = looks.all.single()
        hang(Wall.Dune)
        val now = file("day.jpg").readBytes()
        full(file("day.jpg.new"))
        assertTrue(runCatching { done { pictures.wear(look.folder) } }.isFailure)
        assertArrayEquals(now, file("day.jpg").readBytes())
        assertEquals(Wall.Dune, pictures.wall(false))
        assertArrayEquals(was, File(look.folder, "day.jpg").readBytes())

        val name = look.name
        val kept = File(look.folder, "name")
        full(File(look.folder, "name.new"))
        look.name = "Mine"
        looks.name(look)
        rule.waitUntil(10_000) { settle(); !Files.isSymbolicLink(File(look.folder, "name.new").toPath()) }
        assertEquals(name, kept.readText())
        looks.name(look)
        rule.waitUntil(10_000) { settle(); kept.readText() == "Mine" }
    }

    @Test
    fun `a file takes the place of another whole, or not at all`() {
        val file = file("one").apply { writeText("old") }
        assertTrue(runCatching { file.renew { it.write(1); false } }.isFailure)
        assertEquals("old", file.readText())
        file.renew { it.write("new".toByteArray()); true }
        assertEquals("new", file.readText())
        val taken = file("two").apply { mkdirs(); File(this, "in").writeText("it") }
        assertTrue(runCatching { taken.renew { it.write(1); true } }.isFailure)
        assertEquals("it", File(taken, "in").readText())

        val much = ByteArray(40_000) { it.toByte() }
        assertArrayEquals(much, ByteArrayOutputStream().also { assertEquals(40_000, ByteArrayInputStream(much).copyTo(it, 40_000)) }.toByteArray())
        assertTrue(runCatching { ByteArrayInputStream(much).copyTo(ByteArrayOutputStream(), 39_999) }.isFailure)
    }
}
