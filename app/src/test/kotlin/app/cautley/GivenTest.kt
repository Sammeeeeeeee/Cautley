package app.cautley

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ProviderInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.graphics.asAndroidBitmap
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowToast
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

/** "Set as" in a gallery does what picking the same photo here does, and never leaves anybody without a wallpaper. */
@Config(qualifiers = "en-rGB-w360dp-h780dp-mdpi")
class GivenTest : Rig() {
    /** Shows one file for every address, or none. */
    private class Gallery(private val file: (String) -> File) : ContentProvider() {
        override fun onCreate() = true
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(file(uri.lastPathSegment!!).also { if (!it.exists()) throw FileNotFoundException() }, ParcelFileDescriptor.MODE_READ_ONLY)
        override fun getType(uri: Uri) = "image/png"
        override fun query(uri: Uri, columns: Array<String>?, where: String?, values: Array<String>?, order: String?) = null
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, where: String?, values: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, where: String?, of: Array<String>?) = 0
    }

    private fun file(name: String) = File(app.cacheDir, name)
    private fun uri(name: String): Uri = Uri.parse("content://gallery/$name")

    override fun prepare() {
        ShadowContentResolver.registerProviderInternal("gallery", Gallery(::file).apply { attachInfo(app, ProviderInfo().apply { authority = "gallery"; exported = true }) })
        photo("photo", 900, 600)
    }

    /** Red on the left, blue on the right. */
    private fun photo(name: String, width: Int, height: Int) = file(name).outputStream().use {
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.RED)
            for (y in 0..<height) for (x in width / 2..<width) setPixel(x, y, Color.BLUE)
        }.compress(Bitmap.CompressFormat.PNG, 100, it)
    }

    /** Whether it says that this one cannot be opened. */
    private fun set(uri: Uri): Boolean {
        ShadowToast.reset()
        while (shadowOf(app).nextStartedActivity != null) Unit
        val given = Robolectric.buildActivity(Given::class.java, Intent(Intent.ACTION_ATTACH_DATA).setDataAndType(uri, "image/png")).setup().get()
        rule.waitUntil(20_000) { settle(); given.isFinishing }
        val home = shadowOf(app).nextStartedActivity
        if (home != null) {
            assertEquals(MainActivity::class.java.name, home.component!!.className)
            assertTrue(home.hasCategory(Intent.CATEGORY_HOME))
        }
        val sorry = ShadowToast.getTextOfLatestToast()
        assertEquals("either it is home, or it says why not", home == null, sorry == "This photo can’t be opened")
        return sorry != null
    }

    private fun Picture?.pixels() = this!!.sharp!!.asAndroidBitmap().run { IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }.toList() + width }

    @Test
    fun `it is the same as picking that photo here`() {
        start()
        hang(Wall.Dune)
        choices.hides = .9f
        assertEquals(false, set(uri("photo")))
        val given = pictures.day.pixels()
        assertEquals(360, given.last())
        assertNull(pictures.wall(false))
        assertEquals(.5f, choices.hides)

        hang(Wall.Dune)
        assertTrue(runBlocking { pictures.choose(uri("photo"), false, 360, 780) })
        assertEquals(pictures.day.pixels(), given)
    }

    @Test
    fun `in dark mode it takes the place of a wallpaper that is only for then`() {
        start()
        hang(Wall.Dune)
        RuntimeEnvironment.setQualifiers("+night")
        set(uri("photo"))
        assertNull("without one it is for the day too", pictures.night)
        assertNull(pictures.wall(false))

        hang(Wall.Dune)
        hang(Wall.Moon, dark = true)
        set(uri("photo"))
        assertEquals(Wall.Dune, pictures.wall(false))
        assertNull(pictures.wall(true))
        assertNotNull(pictures.night)
    }

    @Test
    fun `what cannot be opened changes nothing`() {
        start()
        hang(Wall.Dune)
        val before = pictures.day.pixels()
        file("broken").writeBytes(file("photo").readBytes().copyOf(60))
        file("words").writeText("not a photo at all")
        file("empty").writeText("")
        val own = File(app.filesDir, "day.jpg")
        for (uri in listOf(uri("broken"), uri("words"), uri("empty"), uri("gone"), Uri.fromFile(own), Uri.parse("content://nobody/photo"))) {
            assertTrue("$uri", set(uri))
            assertEquals("$uri", Wall.Dune, pictures.wall(false))
            assertEquals("$uri", before, pictures.day.pixels())
        }
    }

    /** All white, and far too big to ever make here as a picture: written straight to the file, a bit for every dot. */
    private fun vast(name: String, width: Int, height: Int) = DataOutputStream(file(name).outputStream()).use { out ->
        fun part(kind: String, of: ByteArray) {
            val all = kind.toByteArray() + of
            out.writeInt(of.size)
            out.write(all)
            out.writeInt(CRC32().apply { update(all) }.value.toInt())
        }
        out.writeLong(-0x76afb1b8f2f5e5f6)
        part("IHDR", ByteBuffer.allocate(13).putInt(width).putInt(height).put(byteArrayOf(1, 0, 0, 0, 0)).array())
        val row = ByteArray(1 + (width + 7) / 8) { if (it == 0) 0 else -1 }
        part("IDAT", ByteArrayOutputStream().also { DeflaterOutputStream(it).use { to -> repeat(height) { to.write(row) } } }.toByteArray())
        part("IEND", ByteArray(0))
    }

    @Test
    fun `one of any size is cut to the screen or refused, and it all opens again`() {
        start()
        vast("200 MP", 16320, 12240)
        photo("dot", 1, 1)
        photo("line", 20_000, 2)
        photo("pole", 2, 20_000)
        for (name in listOf("200 MP", "dot", "line", "pole")) {
            hang(Wall.Dune)
            val refused = set(uri(name))
            if (name == "200 MP") assertEquals("a phone takes these", false, refused)
            assertEquals(name, if (refused) Wall.Dune else null, pictures.wall(false))
            if (!refused) assertEquals(name, 360 to 780, pictures.day!!.sharp!!.run { width to height })
            // What a new start finds.
            assertEquals(name, pictures.day.pixels(), Pictures(app).also { runBlocking { it.load(false) } }.day.pixels())
        }
    }

    @Test
    fun `a gallery offers it for photos only`() {
        fun offers(type: String) = app.packageManager.queryIntentActivities(Intent(Intent.ACTION_ATTACH_DATA).setDataAndType(uri("photo"), type).addCategory(Intent.CATEGORY_DEFAULT), 0).any { it.activityInfo.name == Given::class.java.name }
        assertTrue(offers("image/jpeg"))
        assertEquals(false, offers("video/mp4"))
    }
}
