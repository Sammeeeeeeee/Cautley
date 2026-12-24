package app.cautley

import org.junit.Assert.assertEquals
import org.junit.Test

class CreditsTest {
    @Test fun `all that other apps can say is written down`() {
        val rows = java.io.File("../AUTOMATION.md").readLines().filter { it.startsWith("| `") }.associate { it.split("`")[1] to it }
        val all = mapOf("shade" to Shade.entries, "face" to Face.entries, "type" to Type.entries, "fill" to Fill.entries, "tint" to Tint.entries, "seconds" to Seconds.entries, "day" to Day.entries)
        for ((key, answers) in all) assertEquals(answers.map { it.name }, rows.getValue(key).split("`").filterIndexed { i, _ -> i % 2 == 1 }.drop(1).take(answers.size))
    }

    @Test fun `every photo says where it was found`() = assertEquals(emptyList<Wall>(), Wall.entries.filter { it.photo != 0 && it !in FOUND })

    @Test fun `a licence keeps every word, in paragraphs`() {
        for (name in listOf("apache", "ofl", "mit")) {
            val text = java.io.File("src/main/res/raw/$name.txt").readText()
            fun words(of: String) = of.split(Regex("\\s+")).filter { it.any { letter -> letter != '-' } }
            assertEquals(words(text), words(paragraphs(text).joinToString(" ")))
        }
    }
}
