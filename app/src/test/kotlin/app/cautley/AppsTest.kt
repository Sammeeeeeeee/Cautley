package app.cautley

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppsTest {
    @Test
    fun `an app that stays in the top four keeps its place`() =
        assertEquals(listOf("e", "b", "c", "d"), settle(listOf("a", "b", "c", "d"), listOf("d", "e", "c", "b", "a")))

    @Test
    fun `the first top four is in order of use`() =
        assertEquals(listOf("a", "b", "c", "d"), settle(emptyList(), listOf("a", "b", "c", "d", "e")))

    @Test
    fun `fewer than four apps leave no gaps`() = assertEquals(listOf("b"), settle(listOf("a", "b"), listOf("b")))

    @Test
    fun `accents and capitals do not matter`() = assertEquals("cafe", plain(" Café"))

    @Test
    fun `the start of a name beats the start of a word, then initials, then the middle`() {
        val query = "ma"
        val ranks = listOf("maps", "google maps", "my apps", "gmail").map { match(it, query) }
        assertEquals(listOf(0, 1, 2, 3), ranks)
        assertNull(match("clock", query))
    }

    @Test
    fun `rows ease in without overshooting`() {
        assertEquals(0f, smooth(1f, 2f, 0f))
        assertEquals(1f, smooth(1f, 2f, 3f))
        assertTrue(smooth(0f, 1f, .5f) == .5f)
    }
}
