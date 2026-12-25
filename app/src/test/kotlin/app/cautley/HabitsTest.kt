package app.cautley

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Somebody who opens six apps at any time of the day, for four weeks. 1 June 2026 is a Monday. */
class HabitsTest {
    private val always = listOf("Twitter" to 12, "WhatsApp" to 9, "Instagram" to 7, "Browser" to 6, "Mail" to 4, "Notes" to 2)

    private fun at(day: Int, hour: Int, minute: Int = 0) = Moment("", (MONDAY + day) * 86_400_000 + (hour * 60 + minute) * 60_000L, 0)
    private fun opened(id: String, then: Moment) = Moment(id, then.at, then.ahead)

    private fun life(until: Moment, seed: Int = 1, more: List<Moment> = emptyList()): List<Moment> {
        val random = Random(seed)
        val usual = (0..34).flatMap { day -> always.flatMap { (id, times) -> List(times) { opened(id, at(day, 7 + random.nextInt(16), random.nextInt(60))) } } }
        return (usual + more).sortedBy(Moment::at).filter { it.at < until.at }
    }

    private fun often(past: List<Moment>, now: Moment) = past.groupBy(Moment::id).mapValues { (_, all) -> all.sumOf { Math.pow(.5, now.days(it) / 14.0) }.toFloat() }
    private fun dock(past: List<Moment>, now: Moment, was: Set<String> = emptySet()) = suggest(past, now, often(past, now), was).take(TOP)

    /** In how many of 20 such lives Maps is in the dock. */
    private fun maps(now: Moment, on: List<Moment>) = (1..20).count { seed ->
        val dock = dock(life(now, seed, on.map { opened("Maps", it) }), now)
        assertTrue("what is opened all the time stays", "Twitter" in dock)
        "Maps" in dock
    }

    @Test
    fun `three mornings make a habit, but not for the weekend or the afternoon`() {
        val mornings = (28..30).map { at(it, 8, it - 28) }
        assertTrue(maps(at(31, 8), mornings) >= 18)
        assertEquals(0, maps(at(31, 15), mornings))
        assertEquals(0, maps(at(33, 8), mornings))
    }

    @Test
    fun `once is no habit`() = assertEquals(0, maps(at(31, 8), listOf(at(30, 8))))

    @Test
    fun `an old habit survives the weekend`() = assertTrue(maps(at(28, 8), (14..25).filter { it % 7 < 5 }.map { at(it, 8) }) >= 18)

    @Test
    fun `a habit makes room once it has been followed`() {
        val now = at(31, 8, 20)
        fun chance(more: List<Moment>) = life(now, more = (28..30).map { opened("Maps", at(it, 8)) } + more).let { foresee(it, now, often(it, now)).getValue("Maps") }
        assertTrue(chance(emptyList()) > 2 * chance(listOf(opened("Maps", at(31, 8, 2)))))
    }

    @Test
    fun `what always comes after another app is there by then`() {
        val pairs = (0..30).flatMap { listOf(opened("Bank", at(it, 6 + it * 5 % 17, 10)), opened("Vault", at(it, 6 + it * 5 % 17, 11))) }
        val now = at(31, 13, 1)
        val past = life(now, more = pairs)
        assertFalse("Vault" in dock(past, now))
        assertTrue("Vault" in dock(past + opened("Bank", at(31, 13)), now))
    }

    @Test
    fun `knowing nothing yet, it goes by how often each is opened`() =
        assertEquals(listOf("b", "c", "a"), suggest(emptyList(), at(0, 8), mapOf("a" to 1f, "b" to 5f, "c" to 3f), emptySet()))

    @Test
    fun `in one sitting the dock holds still longer than after a break`() {
        val now = at(31, 12)
        fun changes(pause: Int) = (1..20).sumOf { seed ->
            val past = life(at(31, 12, 0), seed).filter { it.at < now.at - 60 * 60_000 } + opened("Twitter", at(31, 12).let { Moment("", it.at - pause * 60_000L, 0) })
            (dock(past, now, setOf("Mail", "Notes", "Browser", "Instagram")) - setOf("Mail", "Notes", "Browser", "Instagram")).size
        }
        assertTrue(changes(1) < changes(30))
    }

    @Test
    fun `a time is that of the place`() {
        val here = Moment("", 1_782_033_818_000, 60)
        assertEquals(10 * 60 + 23, here.minute)
        assertTrue(here.weekend)
        assertEquals(23 * 60 + 23, Moment("", here.at, 60 + 13 * 60).minute)
        assertFalse(Moment("", here.at, 60 + 14 * 60).weekend)
        assertEquals(20, at(0, 23, 50).apart(at(1, 0, 10)))
    }

    private companion object {
        /** In days since 1970. */
        const val MONDAY = 20_605L
    }
}
