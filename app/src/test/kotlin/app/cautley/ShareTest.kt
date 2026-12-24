package app.cautley

import android.app.Application
import android.app.WallpaperManager
import android.graphics.Rect
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowEnvironment
import org.robolectric.shadows.ShadowWallpaperManager
import java.io.InputStream
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/** The phone gets the same wallpaper as the launcher, and one chosen on the phone afterwards takes the place of ours. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShareTest.Phone::class])
class ShareTest {
    /** Like Android, it gives a wallpaper its number at once, and says which only when all of it is written. */
    @Implements(WallpaperManager::class)
    class Phone : ShadowWallpaperManager() {
        @Implementation
        override fun getWallpaperId(which: Int) = number.also { meanwhile() }

        @Implementation
        override fun setStream(photo: InputStream, seen: Rect?, backup: Boolean, which: Int): Int {
            val mine = ++number
            begun.release()
            written.tryAcquire(10, TimeUnit.SECONDS)
            return mine
        }
    }

    private val pictures = Pictures(ApplicationProvider.getApplicationContext<Application>())
    private suspend fun hang(wall: Wall) = pictures.choose(wall, false, 360, 780)
    private suspend fun hangs(wall: Wall?) {
        pictures.look(false)
        assertEquals(wall, pictures.wall(false))
    }

    @Test
    fun `whoever comes back before the phone is done finds their wallpaper`() = runBlocking {
        ShadowEnvironment.addExternalDir("sdcard")
        for (wall in listOf(Wall.Moon, Wall.Horse)) {
            hang(wall)
            val sharing = async(Dispatchers.IO) { pictures.share(false) }
            begun.acquire()
            hangs(wall)
            written.release()
            sharing.await()
            hangs(wall)
        }
        number++
        hangs(null)
    }

    @Test
    fun `whoever comes back at the very moment the phone is done finds their wallpaper`() = runBlocking {
        ShadowEnvironment.addExternalDir("sdcard")
        hang(Wall.Moon)
        meanwhile = {
            meanwhile = {}
            written.release()
            runBlocking { pictures.share(false) }
        }
        hangs(Wall.Moon)
        assertNotNull(pictures.day)
        hangs(Wall.Moon)
    }

    @Test
    fun `wallpapers that came along to another phone stay`() = runBlocking {
        ShadowEnvironment.addExternalDir("sdcard")
        hang(Wall.Moon)
        written.release()
        pictures.share(false)
        // Another phone got the launcher at another time, and has numbers of its own.
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("home", 0).edit().putLong("sharedOn", 1).commit()
        number = 3
        val there = Pictures(app)
        there.load(false)
        there.look(false)
        assertEquals(Wall.Moon, there.wall(false))
        assertNotNull(there.day)
        // From here on it is as it was on the first.
        written.release()
        there.share(false)
        assertEquals("the phone gets it too", 4, number)
        there.look(false)
        assertEquals(Wall.Moon, there.wall(false))
        number++
        there.look(false)
        assertNull(there.wall(false))
        begun.drainPermits()
        Unit
    }

    private companion object {
        @Volatile var number = 7
 /** What happens just after the phone has said which it has. */
 var meanwhile = {}
        val begun = Semaphore(0)
        val written = Semaphore(0)
    }
}
