package app.cautley

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random

/** What the dock and the pills go by goes on learning on the phone. */
@RunWith(RobolectricTestRunner::class)
class HunchTest {
    private val app = RuntimeEnvironment.getApplication()
    private fun first(name: String) = Hunch(ByteBuffer.wrap(File("src/main/res/raw/$name").readBytes()))
    private fun at(day: Int, minute: Int, id: String) = Moment(id, (20_605L + day) * 86_400_000 + minute * 60_000L, (20_605L + day) * 86_400_000 + minute * 60_000L + 40_000, ahead = 0)

    /** Somebody who always goes through three apps in a row, which hardly anyone does. */
    private fun round(days: Int, seed: Int = 1) = Random(seed).let { random ->
        (0 until days).flatMap { day -> (0..5).flatMap { turn -> (480 + turn * 120 + random.nextInt(100)).let { listOf(at(day, it, "A"), at(day, it + 1, "B"), at(day, it + 2, "C")) } } }
    }

    @Test
    fun `it knows which way to learn`() {
        val past = round(6)
        for (name in listOf("hunch", "nudge")) {
            val numbers = first(name).numbers()
            val asked = mapOf("B" to past[89].at - 300_000, "D" to past[89].at - 60_000)
            val slope = FloatArray(numbers.size)
            Hunch(numbers).regret(past.subList(0, 90), past[90], asked, slope)
            fun wrong(i: Int, by: Float) = Hunch(numbers.copyOf().also { it[i] += by }).regret(past.subList(0, 90), past[90], asked)!!
            // The steepest ones, of every part of it.
            for (part in numbers.indices.chunked(200)) part.sortedByDescending { abs(slope[it]) }.take(3).forEach {
                val seen = (wrong(it, .001f) - wrong(it, -.001f)) / .002f
                assertEquals("$name $it", seen, slope[it], max(.002f, abs(seen) * .05f))
            }
        }
    }

    @Test
    fun `a night makes it better at what somebody does, and it remembers`() = runBlocking {
        val wits = Wits(app, R.raw.hunch, "hunch")
        val past = round(40)
        val places = past.indices.drop(500)
        val before = wits.now.regret(past, places) { emptyMap() }
        assertTrue(wits.learn(past))
        val after = wits.now.regret(past, places) { emptyMap() }
        assertTrue("$before to $after", after < before)
        assertEquals(after, Wits(app, R.raw.hunch, "hunch").now.regret(past, places) { emptyMap() }, 1e-6)
        // What it learnt goes with what it came with, and with nothing else.
        File(app.filesDir, "hunch.own").run { renameTo(File(path.replace("hunch", "nudge"))) }
        assertTrue(first("nudge").numbers().contentEquals(Wits(app, R.raw.nudge, "nudge").now.numbers()))
    }

    @Test
    fun `what is no use is not kept`() = runBlocking {
        val wits = Wits(app, R.raw.hunch, "hunch")
        assertFalse(wits.learn(round(3)))
        // For a month one thing, and then all of it the other way round.
        val past = round(20) + round(5, 2).map { Moment("CBA"["ABC".indexOf(it.id)].toString(), it.at + 20 * 86_400_000L, it.until + 20 * 86_400_000L, ahead = 0) }
        val before = wits.now.regret(past, past.indices.toList().takeLast(90)) { emptyMap() }
        wits.learn(past)
        assertTrue(wits.now.regret(past, past.indices.toList().takeLast(90)) { emptyMap() } <= before)
    }
}
