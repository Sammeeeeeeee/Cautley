package app.cautley

import org.junit.Assert.assertEquals
import org.junit.Test

class SunTest {
    private fun of(day: Int, latitude: Double, longitude: Double) = daylight(day, latitude, longitude).run { listOf(start, endInclusive) }

    @Test
    fun `London in midwinter and midsummer`() {
        // 23 December: 08:05 to 15:55. 21 June: 03:43 to 20:21, both UTC.
        of(357, 51.5, -.1).zip(listOf(485.0, 955.0)).forEach { (found, real) -> assertEquals(real, found, 3.0) }
        of(172, 51.5, -.1).zip(listOf(223.0, 1221.0)).forEach { (found, real) -> assertEquals(real, found, 3.0) }
    }

    @Test
    fun `the far north has days without a sun, and nights without a dark`() {
        assertEquals(0.0, of(357, 78.2, 15.6).let { it[1] - it[0] }, .001)
        assertEquals(1440.0, of(172, 78.2, 15.6).let { it[1] - it[0] }, .001)
    }
}
