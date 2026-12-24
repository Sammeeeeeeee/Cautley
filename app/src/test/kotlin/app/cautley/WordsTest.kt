package app.cautley

import org.junit.Assert.assertEquals
import org.junit.Test

class WordsTest {
    private val english = mapOf(5 to "five", 7 to "seven", 9 to "nine", 12 to "twelve", 40 to "forty", 45 to "forty-five")
    private val french = mapOf(9 to "neuf", 5 to "cinq", 12 to "douze", 51 to "cinquante-et-un")

    @Test
    fun `English says it the way people do`() {
        assertEquals(listOf("nine", "o’clock"), words(9, 0, true, english::getValue))
        assertEquals(listOf("nine", "oh", "five"), words(21, 5, true, english::getValue))
        assertEquals(listOf("twelve", "forty", "five"), words(0, 45, true, english::getValue))
    }

    @Test
    fun `a date keeps only the dots between numbers`() {
        assertEquals("Sun 21 Jun", undotted("Sun, 21 Jun"))
        assertEquals("So 21 Juni", undotted("So., 21. Juni"))
        assertEquals("su 21.6", undotted("su 21.6."))
        assertEquals("ne 21. 6", undotted("ne 21. 6."))
    }

    @Test
    fun `other languages only count, in at most three lines`() {
        assertEquals(listOf("neuf"), words(9, 0, false, french::getValue))
        assertEquals(listOf("neuf", "cinq"), words(9, 5, false, french::getValue))
        assertEquals(listOf("douze", "cinquante", "et un"), words(12, 51, false, french::getValue))
    }
}
