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

    @Test
    fun `the sun is on its way by day, and the moon by night`() {
        // 21 June 2026 in London: noon is at 13:02 there, and the middle of the night twelve hours later.
        val day = 20_625 * 1440.0
        sky(day + 722, 51.5, -.1).let { (up, through) -> assertEquals(true, up); assertEquals(.5f, through, .02f) }
        sky(day + 1442, 51.5, -.1).let { (up, through) -> assertEquals(false, up); assertEquals(.5f, through, .02f) }
        // In Auckland that same moment is on another day.
        assertEquals(true, sky(day + 1442, -36.8, 174.8).first)
    }
}
