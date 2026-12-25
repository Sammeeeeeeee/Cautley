package app.cautley

import android.app.WallpaperManager
import android.graphics.Rect
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowWallpaperManager
import java.io.InputStream
import java.time.Duration
import kotlin.random.Random

/** The same choices always look the same, however they came about. */
@Config(qualifiers = "en-rGB-w360dp-h780dp-mdpi", shadows = [RouteTest.Phone::class])
class RouteTest : Rig() {
    /** Says which number a wallpaper got. To Robolectric each of them is 1. */
    @Implements(WallpaperManager::class)
    class Phone : ShadowWallpaperManager() {
        @Implementation
        override fun setStream(photo: InputStream, seen: Rect?, backup: Boolean, which: Int): Int {
            super.setStream(photo, seen, backup, which)
            return getWallpaperId(which)
        }
    }

    private val random = Random(7)
    private fun <T> deal(all: List<T>) = generateSequence { all.shuffled(random) }.flatten().take(MIXES).toList()
    private val faces = deal(Face.entries)
    private val types = deal(Type.entries)
    private val fills = deal(Fill.entries)
    private val tints = deal(Tint.entries)
    private val seconds = deal(Seconds.entries)
    private val days = deal(Day.entries)
    private val walls = deal(Wall.entries)

    private fun mix(i: Int) {
        choices.face = faces[i]
        choices.type = types[i]
        choices.fill = fills[i]
        choices.tint = tints[i]
        choices.seconds = seconds[i]
        choices.day = days[i]
        choices.behind = i % 3 > 0
        done { pictures.choose(walls[i], false, 360, 780) }
    }

    /** Whether the launcher is still at work behind the scenes, as it is until it knows what the clock goes behind. */
    private fun busy() = Thread.getAllStackTraces().any { (thread, at) -> thread.name.startsWith("DefaultDispatcher") && at.any { it.className.startsWith("app.cautley.") } }

    /** Once everything has come to rest. */
    private fun rested(): IntArray {
        Thread.sleep(100)
        rule.waitUntil(60_000) { settle(); !busy() }
        rule.mainClock.advanceTimeBy(2500)
        settle()
        return look().run { IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) } }
    }

    @Test
    fun `it does not matter what was there before, nor whether the launcher has started again`() {
        // Every frame would take 15 ms of the phone's time.
        ShadowChoreographer.setFrameDelay(Duration.ofNanos(1000))
        start()
        val first = List(MIXES) {
            mix(it)
            generateSequence(::rested).windowed(4).first { last -> last.all(last[0]::contentEquals) }[0]
        }
        for (i in first.indices.shuffled(random)) {
            mix(i)
            rule.waitUntil(20_000) { rested().contentEquals(first[i]) }
        }
        for (i in first.indices) {
            mix(i)
            restart()
            // By now the sun has moved on a little.
            rule.waitUntil(20_000) { differ(first[i], rested()) < 10 }
        }
    }

    private companion object {
        const val MIXES = 22
    }
}
