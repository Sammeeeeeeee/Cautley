package app.cautley

import org.junit.Assume.assumeTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import java.io.File

/** Takes a picture of every clock in the file that GALLERY names: face, type, fill, tint, seconds, day, wallpaper, and then what else is on. With NIGHT, in the dark. */
class Gallery : Rig() {
    override fun prepare() {
        if (System.getenv("NIGHT") != null) RuntimeEnvironment.setQualifiers("+night")
    }

    @Test
    fun pictures() {
        val list = System.getenv("GALLERY")?.let(::File)?.readLines()?.filter(String::isNotBlank).orEmpty()
        assumeTrue(list.isNotEmpty())
        start()
        var hung: String? = null
        for ((i, line) in list.withIndex()) {
            val all = line.split(" ")
            if (all[6] != hung) hang(Wall.valueOf(all[6]))
            hung = all[6]
            rule.runOnUiThread {
                choices.face = Face.valueOf(all[0])
                choices.type = Type.valueOf(all[1])
                choices.fill = Fill.valueOf(all[2])
                choices.tint = Tint.valueOf(all[3])
                choices.seconds = Seconds.valueOf(all[4])
                choices.day = Day.valueOf(all[5])
                choices.behind = "behind" in all
            }
            settle()
            if ("edit" in all) edit()
            rule.mainClock.advanceTimeBy(2500)
            settle()
            shot("%03d_%s".format(i, line.replace(' ', '_')))
            if ("edit" in all) tap("Done")
        }
    }
}
