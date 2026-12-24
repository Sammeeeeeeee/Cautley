package app.cautley

import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** Taps everything there is to choose, on every layout. Each has to make the clock look different from all the others. */
@Config(qualifiers = "en-rGB-w360dp-h780dp-mdpi")
class EditorTest : Rig() {
    @Test fun stacked() = every(Face.Stacked)
    @Test fun line() = every(Face.Line)
    @Test fun hour() = every(Face.Hour)
    @Test fun dial() = every(Face.Dial)
    @Test fun words() = every(Face.Words)
    @Test fun loose() = every(Face.Loose)
    @Test fun corner() = every(Face.Corner)
    @Test fun sun() = every(Face.Sun)

    private fun every(face: Face) {
        start()
        hang(Wall.Saguaro)
        edit()
        val alike = mutableListOf<String>()
        fun tab(name: String, options: List<String>) {
            tap(name)
            val seen = options.map { option ->
                choose(option)
                option to clock()
            }
            for ((i, one) in seen.withIndex()) for (other in seen.drop(i + 1)) if (differ(one.second, other.second) < 40) alike += "$name: ${one.first} and ${other.first}"
            // The slider takes the place of the other colours until it is put away.
            if (options.last() == Tint.Hue.says) tap(options.last())
            choose(options[0])
        }
        tab("Layout", Face.entries.map(Face::says))
        choose(face.says)
        tab("Typeface", Type.entries.map(Type::says))
        tab("Fill", Fill.entries.map(Fill::says))
        tab("Colour", Tint.entries.map(Tint::says))
        tab("Seconds", Seconds.entries.map(Seconds::says))
        tab("Date", Day.entries.map(Day::says))
        assertEquals(emptyList<String>(), alike)
    }
}
