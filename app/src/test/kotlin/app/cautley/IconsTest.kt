package app.cautley

import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Test

/** Whatever is tapped, and however fast, every icon ends up in the style chosen last. */
class IconsTest : Rig() {
    override fun prepare() { for (i in 0 until 40) install("Extra$i", 0xFF000000.toInt() or (i * 6000)) }

    @Test
    fun `a change of mind changes them all`() {
        start()
        val apps = own<Apps>("apps")
        rule.waitUntil(30_000) { settle(); apps.used.size == 45 && apps.used.all { it.list != null } }
        val style = Art::class.java.getDeclaredField("style").apply { isAccessible = true }
        fun choose(name: String): Job {
            choices.homeIcons = name
            choices.listIcons = name
            return app.cautley.work.launch { apps.draw() }
        }
        fun Job.done(): Long {
            val since = System.nanoTime()
            while (isActive) Thread.sleep(1)
            return (System.nanoTime() - since) / 1_000_000
        }
        repeat(4) {
            choose(ONE).done()
            val time = choose(TILE).done()
            choose(ONE).done()
            val first = choose(TILE)
            Thread.sleep(time / 4)
            val second = choose(REAL)
            first.done()
            second.done()
            assertEquals(setOf(REAL), (apps.dock.map { style.get(it.home) } + apps.used.map { style.get(it.list) }).toSet())
        }
    }
}
