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

    private fun rank(name: String, query: String) = match(plain(name), words(name), query)

    @Test
    fun `the start of any word beats initials and the middle`() {
        assertEquals(listOf(0f, 1f, 1f, 1.5f, 1.5f), listOf("Ma", "Maps", "Google Maps", "My Apps", "Gmail").map { rank(it, "ma") })
        assertEquals(1f, rank("YouTube", "tube"))
        assertEquals(1.5f, rank("YouTube", "yt"))
        assertNull(rank("Clock", "ma"))
    }

    @Test
    fun `slips of the thumb still find the app`() {
        for ((typed, name) in listOf(
            "istagram" to "Instagram", "spotfy" to "Spotify", "whastapp" to "WhatsApp", "calender" to "Calendar",
            "yuotube" to "YouTube", "monso" to "Monzo", "wtsp" to "WhatsApp", "goggle" to "Google Maps",
        )) assertTrue("$typed should find $name", rank(name, typed)!! >= SURE)
    }

    @Test
    fun `a question is not an app`() {
        for (name in listOf("Best Buy", "Camera", "Samsung Internet", "Calendar", "Maps", "Weather"))
            assertNull(name, rank(name, "best ramen in soho"))
        assertNull(rank("Camera", "ramen"))
    }

    @Test
    fun `rows ease in without overshooting`() {
        assertEquals(0f, smooth(1f, 2f, 0f))
        assertEquals(1f, smooth(1f, 2f, 3f))
        assertTrue(smooth(0f, 1f, .5f) == .5f)
    }
}
