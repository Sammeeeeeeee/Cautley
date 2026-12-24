package app.cautley

import android.graphics.Matrix
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Everything the clock can be, put together in every way there is. */
@RunWith(RobolectricTestRunner::class)
class FormTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val small = Cut.small(context)

    /** What is wrong with a clock, in words. */
    private fun wrong(wish: Wish, room: Float, high: Float, text: Float): List<String> {
        val form = form(wish, room, high, 1f, text)
        val rest = form.rest
        val faults = mutableListOf<String>()
        val figures = form.places.map { mark ->
            val shape = when (mark.says) { TENS, ONES -> any(wish.cut); SPELT -> any(wish.cut, wish.spelt); else -> mark.shape ?: drawn(mark.says, wish.cut.type, hands) }
            mark to Path().also { wish.cut.lay(mark, mark.says, shape, mark.at, 1f, Matrix(), it) }
        }
        fun box(path: Path) = RectF().also { path.computeBounds(it, true) }
        val slack = if (wish.face == Face.Sun) 30f else 1.5f
        fun inside(name: String, box: RectF) {
            if (box.left < -room / 2 - slack || box.right > room / 2 + slack) faults += "$name is off the side: ${box.left} to ${box.right}"
            if (box.top < -high - 1) faults += "$name is off the top: ${box.top} of ${-high}"
        }
        for ((mark, path) in figures) {
            inside(mark.says, box(path))
            // Tails may go behind it.
            val hidden = (mark.at.y + 30) / (mark.at.y - box(path).top)
            if (wish.face != Face.Sun && hidden > .25f) faults += "the dock hides ${(hidden * 100).toInt()} % of ${mark.says}"
        }
        // Between any two things that are not letters of the same row, there is some air.
        fun touches(one: Path, other: Path) = RectF.intersects(box(one), box(other)) &&
            Path(one).run { op(other, Path.Op.INTERSECT); !isEmpty && box(this).let { it.width() > .5f && it.height() > .5f } }
        for (i in figures.indices) for (j in 0 until i) if (touches(figures[i].second, figures[j].second)) faults += "${figures[i].first.says} touches ${figures[j].first.says}"
        val strips = listOfNotNull(rest.tape?.let { "tape" to it }, rest.week?.let { "week" to it }).map { (name, it) -> name to RectF(it.left, it.top - DISC, it.right, it.top + DISC) }
        val words = "words" to RectF(rest.words.left, rest.words.top - text, rest.words.right, rest.words.top + .36f * text)
        for ((name, it) in strips + words) {
            inside(name, it)
            val path = Path().apply { addRect(it, Path.Direction.CW) }
            for ((mark, other) in figures) if (touches(path, other)) faults += "$name touches ${mark.says}"
        }
        for ((i, one) in (strips + words).withIndex()) for (other in (strips + words).take(i)) if (RectF.intersects(one.second, other.second)) faults += "${one.first} touches ${other.first}"
        if (rest.words.width < 100) faults += "the words have only ${rest.words.width}"
        rest.week?.let { if ((it.width - 2 * DISC) / 6 < 26) faults += "the disc of today covers the day before" }
        rest.disc?.let { way ->
            for (second in 0 until 60) {
                val at = way(second / 60f)
                val disc = Path().apply { addCircle(at.x, at.y, DISC + 2f, Path.Direction.CW) }
                val round = box(disc)
                inside("disc", RectF(round).apply { inset(2f, 2f) })
                if (round.bottom > -30) faults += "disc goes under the dock at $second: $at"
                for ((mark, other) in figures) if (touches(disc, other)) faults += "disc touches ${mark.says} at $second"
                for ((name, it) in strips + words) if (RectF.intersects(it, round)) faults += "disc touches $name at $second"
            }
        }
        return faults
    }
    private val hands = Hands(0)

    /** Every digit at once, or the room that any of these words takes. */
    private val digits = HashMap<Cut, Path>()
    private fun any(cut: Cut) = digits.getOrPut(cut) { Path().also { all -> for (d in '0'..'9') all.op(cut[d.toString()].run { Path(path).apply { offset(-middle, 0f) } }, Path.Op.UNION) } }
    private fun any(cut: Cut, words: List<String>) = words.map { cut[it] }.let { all -> Path().apply { addRect(0f, -all.maxOf { it.high }, all.maxOf { it.wide }, all.maxOf { it.low }, Path.Direction.CW) } }

    private fun sweep(type: Type) {
        val said = listOf(listOf("1", "0", "2", "7"), listOf("2", "3", "4", "8"))
        val words = listOf(listOf("ten", "twenty", "seven"), listOf("eight", "o’clock"), listOf("neuf"), listOf("twelve", "thirty"))
        val spelt = List(60) { words(1, it, true) { n -> SPELL[n] }.drop(1).joinToString(" ").ifEmpty { "zero" } }
        val faults = LinkedHashMap<String, Int>()
        var count = 0
        for ((wide, high, text) in ROOMS) for (face in Face.entries) for (seconds in Seconds.entries) for (day in Day.entries) {
            val cut = Cut.of(context, type, if (seconds == Seconds.Weight) type.heaviest else type.weight)
            val all = when (face) { Face.Dial -> listOf(listOf(DIAL)); Face.Sun -> listOf(listOf(SUN), listOf(MOON)); Face.Words -> words; else -> said }
            for (it in all) for (through in if (face == Face.Sun) listOf(0f, .3f, .5f, 1f) else listOf(.5f)) {
                count++
                val date = if (day == Day.Row) "Wed 24" else if (day == Day.Between) "WEDNESDAY 24 SEPTEMBER" else ""
                for (fault in wrong(Wish(face, cut, small, it, seconds, day, date, spelt, through), wide, high, text)) faults.merge("$face $type $seconds $day ${wide.toInt()}x${high.toInt()}/${text.toInt()} $it $through: ${fault.replace(Regex("at \\d+.*"), "").replace(Regex("\\.\\d+"), "")}", 1, Int::plus)
            }
        }
        System.getenv("SHOTS")?.let { File(it, "sweep_$type.txt").writeText("$count clocks\n" + faults.entries.joinToString("\n") { "${it.key} (${it.value})" }) }
        assertEquals("Out of $count clocks", emptyList<String>(), faults.keys.take(40))
    }

    @Test fun familjen() = sweep(Type.Familjen)
    @Test fun hairline() = sweep(Type.Hairline)
    @Test fun condensed() = sweep(Type.Condensed)
    @Test fun serif() = sweep(Type.Serif)
    @Test fun wide() = sweep(Type.Wide)
    @Test fun tall() = sweep(Type.Tall)
    @Test fun dots() = sweep(Type.Dots)
    @Test fun bubble() = sweep(Type.Bubble)

    private companion object {
        /** Phones, then with everything on them as big as Android allows, a foldable that is open, and a tablet both ways up. */
        val ROOMS = listOf(Triple(312f, 660f, 11f), Triple(364f, 720f, 11f), Triple(312f, 540f, 11f), Triple(312f, 660f, 22f), Triple(229f, 470f, 22f), Triple(625f, 640f, 11f), Triple(752f, 1080f, 11f), Triple(1232f, 600f, 11f))
        val SPELL = List(60) { n ->
            val ones = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen")
            val tens = listOf("", "", "twenty", "thirty", "forty", "fifty")
            if (n < 20) ones[n] else tens[n / 10] + if (n % 10 > 0) " " + ones[n % 10] else ""
        }
    }
}
