package app.cautley

import android.app.Activity
import android.app.WallpaperInfo
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.service.wallpaper.WallpaperService
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowWallpaperManager
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream

/** Muzei as the wallpaper: seen as sharp as one of ours, always the newest, and never knocked out. */
@Config(qualifiers = "en-rGB-w360dp-h780dp-mdpi", shadows = [MuzeiTest.Phone::class])
class MuzeiTest : Rig() {
    @Implements(WallpaperManager::class)
    class Phone : ShadowWallpaperManager() {
        @Implementation override fun getWallpaperId(which: Int) = number
        @Implementation override fun getWallpaperInfo() = if (live) info else null
        @Implementation override fun setStream(photo: InputStream, seen: Rect?, backup: Boolean, which: Int): Int {
            live = false
            return ++number
        }
    }

    /** What Muzei shows to others. */
    private inner class Museum : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, columns: Array<String>?, where: String?, values: Array<String>?, order: String?) = MatrixCursor(columns).apply {
            assertEquals("content://com.google.android.apps.muzei/artwork", "$uri")
            if (work > 0) addRow(columns!!.map { mapOf("_id" to work.toLong(), "title" to "The Starry Night", "byline" to "Vincent van Gogh")[it] })
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            if (work == 0) throw FileNotFoundException()
            val file = File(app.cacheDir, "art$work.png")
            file.outputStream().use { Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply { eraseColor(COLOURS[work]) }.compress(Bitmap.CompressFormat.PNG, 100, it) }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun getType(uri: Uri) = "vnd.android.cursor.dir/vnd.muzei.artwork"
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, where: String?, values: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, where: String?, of: Array<String>?) = 0
    }

    override fun prepare() {
        live = false
        work = 1
        info = ReflectionHelpers.callConstructor(sun.misc.Unsafe::class.java).allocateInstance(WallpaperInfo::class.java) as WallpaperInfo
        ReflectionHelpers.setField(info, "mService", ResolveInfo().apply { serviceInfo = ServiceInfo().apply { packageName = Muzei.APP; name = "$packageName.Wall" } })
    }

    private fun muzei() {
        install("Muzei", 0xFF455A64.toInt(), Muzei.APP)
        ShadowContentResolver.registerProviderInternal("com.google.android.apps.muzei", Museum().apply { attachInfo(app, ProviderInfo().apply { authority = "com.google.android.apps.muzei"; exported = true }) })
        shadowOf(app.packageManager).run {
            addServiceIfNotPresent(ComponentName(Muzei.APP, "${Muzei.APP}.Wall"))
            addIntentFilterForService(ComponentName(Muzei.APP, "${Muzei.APP}.Wall"), IntentFilter(WallpaperService.SERVICE_INTERFACE))
        }
    }

    /** As when Android has asked, and the answer was yes. */
    private fun activate() {
        live = true
        number++
    }
    private fun come() {
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        settle()
    }
    private fun sees(colour: Int) = rule.waitUntil(20_000) {
        settle()
        pictures.of(false)?.sharp?.let { it.width == 360 } == true && look().getPixel(180, 300) == colour
    }

    @Test
    fun `without Muzei there is a way to get it`() {
        start()
        edit()
        tap("Wallpaper")
        find("Your own photo").assertExists()
        find("Muzei").assertDoesNotExist()
        shot("get")
        tap("Get Muzei")
        assertEquals("market://details?id=${Muzei.APP}", shadowOf(app).nextStartedActivity.dataString)
    }

    @Test
    fun `Android is asked, and from then on every new work is seen`() {
        muzei()
        restart()
        hang(Wall.Dune)
        hang(Wall.Moon, dark = true)
        done { pictures.share(false) }
        edit()
        tap("Wallpaper")
        shot("offer")
        tap("Muzei")
        shadowOf(app).nextStartedActivity.run {
            assertEquals(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER, action)
            @Suppress("DEPRECATION")
            assertEquals("${Muzei.APP}.Wall", getParcelableExtra<ComponentName>(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT)!!.className)
        }
        // Not until it is so.
        assertEquals(Wall.Dune, pictures.wall(false))
        activate()
        val asked = shadowOf(rule.activity).nextStartedActivityForResult.intent
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.runOnUiThread { shadowOf(rule.activity).receiveResult(asked, Activity.RESULT_OK, null) }
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        sees(COLOURS[1])
        shot("muzei")
        assertNull(pictures.day)
        assertTrue(pictures.muzei(false))
        // What dark mode has to itself is another matter.
        assertEquals(Wall.Moon, pictures.wall(true))

        // Even while nobody has gone anywhere.
        work = 2
        app.contentResolver.notifyChange(Uri.parse("content://com.google.android.apps.muzei/artwork"), null)
        sees(COLOURS[2])
        // Each work that hung can be hung again.
        assertEquals(listOf(null, null, Wall.Dune), pictures.past.map(Past::wall))
        assertEquals("The Starry Night, Vincent van Gogh", pictures.past.first().says)

        // It stays the phone's wallpaper, or nothing new would come.
        done { pictures.share(false) }
        assertTrue(live)
    }

    @Test
    fun `where it hangs already one tap is enough, and one of ours takes its place again`() {
        muzei()
        activate()
        restart()
        sees(COLOURS[1])
        edit()
        tap("Wallpaper")
        find("Muzei").performTouchInput { longClick() }
        rule.waitUntil(20_000) { settle(); rule.onAllNodes(hasText("The Starry Night, Vincent van Gogh")).fetchSemanticsNodes().isNotEmpty() }
        hang(Wall.Dune)
        hang(Wall.Moon, dark = true)
        assertFalse(pictures.muzei(false))
        while (shadowOf(app).nextStartedActivity != null) Unit
        tap("Muzei")
        assertNull(shadowOf(app).nextStartedActivity)
        sees(COLOURS[1])
        assertNotNull("not until the tick", pictures.day)
        tap("Done")
        rule.waitUntil(20_000) { settle(); pictures.day == null }
        // What dark mode has to itself is another matter.
        assertEquals(Wall.Moon, pictures.wall(true))
        hang(Wall.Moon)
        done { pictures.share(false) }
        assertFalse(live)
        come()
        assertEquals(Wall.Moon, pictures.wall(false))
    }

    @Test
    fun `a look with Muzei brings back what hangs there now, and elsewhere what hung then`() {
        muzei()
        activate()
        restart()
        sees(COLOURS[1])
        val folder = File(app.cacheDir, "look").apply { mkdirs() }
        done { pictures.save(folder) }
        hang(Wall.Dune)
        work = 2
        done { pictures.wear(folder) }
        assertNull(pictures.day)
        come()
        sees(COLOURS[2])

        live = false
        number++
        done { pictures.wear(folder) }
        assertNotNull(pictures.day)
        assertNull(pictures.wall(false))
    }

    @Test
    fun `before Muzei has anything to show, the phone's own colours do`() {
        muzei()
        activate()
        work = 0
        restart()
        assertTrue(pictures.muzei)
        assertNull(pictures.of(false)?.sharp)
        work = 1
        app.contentResolver.notifyChange(Uri.parse("content://com.google.android.apps.muzei/artwork"), null)
        sees(COLOURS[1])
    }

    private companion object {
        val COLOURS = listOf(0, 0xFF204060.toInt(), 0xFF603020.toInt())
        var number = 7
        var live = false
        var work = 1
        lateinit var info: WallpaperInfo
    }
}
