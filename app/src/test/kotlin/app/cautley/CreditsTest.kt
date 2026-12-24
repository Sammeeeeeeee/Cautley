package app.cautley

import org.junit.Assert.assertEquals
import org.junit.Test

class CreditsTest {
    @Test fun `every photo says where it was found`() = assertEquals(emptyList<Wall>(), Wall.entries.filter { it.photo != 0 && it !in FOUND })

    @Test fun `a licence keeps every word, in paragraphs`() {
        for (name in listOf("apache", "ofl")) {
            val text = java.io.File("src/main/res/raw/$name.txt").readText()
            fun words(of: String) = of.split(Regex("\\s+")).filter { it.any { letter -> letter != '-' } }
            assertEquals(words(text), words(paragraphs(text).joinToString(" ")))
        }
    }
}
