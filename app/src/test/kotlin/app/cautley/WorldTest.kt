package app.cautley

import android.provider.Settings
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.TimeZone

/** The time in another town, on the line with the clock. */
class WorldTest : Rig() {
    private val asked = mutableListOf<String>()
    private val usual = Forecast.ask
    private val mumbai = Abroad.of("Mumbai, Maharashtra, India", "Asia/Kolkata")

    @Before fun listen() { Forecast.ask = { synchronized(asked) { asked += it }; throw IOException() } }
    @After fun hush() { Forecast.ask = usual }

    private fun on(text: String) = rule.onNode(hasText(text))
    private fun gone(text: String) = on(text).assertDoesNotExist()
    private fun has(text: String) = rule.waitUntil(20_000) { settle(); rule.onAllNodes(hasText(text) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
    private fun type(name: String) = rule.onNode(hasContentDescription("Town")).performTextReplacement(name)
    private fun pick(name: String) {
        has(name)
        rule.onNode(hasText(name) and hasClickAction()).performClick()
        settle()
    }

    private fun room() {
        rule.onRoot().performTouchInput { longClick(Offset(centerX, height * .15f)) }
        settle()
        rule.onNode(hasText("World time") and hasClickAction()).performScrollTo().performClick()
        settle()
    }

    @Test
    fun `it stands with the clock while it is another time there`() {
        choices.events = false
        choices.alarm = false
        start()
        choices.world = mumbai
        settle()
        shot("world")
        on("14:53  Mumbai").assertIsDisplayed()
        // It was still yesterday there.
        choices.world = Abroad.of("Honolulu, United States", "Pacific/Honolulu")
        settle()
        on("Sat 23:23  Honolulu").assertIsDisplayed()
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "12")
        choices.world = Abroad.of("New York, United States", "America/New_York")
        settle()
        rule.onNode(hasText("5:23", true) and hasText("New York", true)).assertIsDisplayed()
        // Lisbon goes by the same clock as London.
        choices.world = Abroad.of("Lisbon, Portugal", "Europe/Lisbon")
        settle()
        rule.onNode(hasText("Lisbon", true)).assertDoesNotExist()
        choices.world = mumbai
        settle()
        rule.onNode(hasText("Mumbai", true)).assertExists()
        // Once they are there themselves, it goes.
        rule.runOnUiThread {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
            own<Visit>("visit").now++
        }
        settle()
        rule.onNode(hasText("Mumbai", true)).assertDoesNotExist()
    }

    @Test
    fun `its name makes way for what comes next`() {
        choices.day = Day.Line
        choices.alarm = false
        choices.events = false
        choices.world = mumbai
        start()
        on("14:53  Mumbai").assertIsDisplayed()
        on("14:53").assertIsNotDisplayed()
        choices.events = true
        rule.waitUntil(20_000) { settle(); rule.onAllNodes(hasText("Lunch with Alex", true)).fetchSemanticsNodes().isNotEmpty() }
        shot("world-short")
        on("14:53  Mumbai").assertIsNotDisplayed()
        on("14:53").assertIsDisplayed()
        rule.onNode(hasText("Lunch with Alex", true)).assertIsDisplayed()
    }

    @Test
    fun `cities are found without the internet, and cleared away again`() {
        start()
        room()
        type("japan")
        pick("Tokyo, Japan")
        assertEquals(Abroad.of("Tokyo, Japan", "Asia/Tokyo"), choices.world)
        asked.clear()
        type("new york")
        pick("New York, United States")
        assertEquals("America/New_York", "${choices.world?.zone}")
        assertEquals(emptyList<String>(), asked)
        type("Lisbon")
        pick("Lisbon, Portugal")
        shot("world-room")
        restart()
        assertEquals("Lisbon", choices.world?.town)
        room()
        type("")
        settle()
        assertNull(choices.world)
    }

    @Test
    fun `any other town is asked for`() {
        start()
        room()
        type("Leeds")
        rule.waitUntil(20_000) { settle(); rule.onAllNodes(hasText("No connection")).fetchSemanticsNodes().isNotEmpty() }
        Forecast.ask = {
            synchronized(asked) { asked += it }
            """{"results":[{"name":"Mumbai","latitude":19.07,"longitude":72.88,"timezone":"Asia/Kolkata","admin1":"Maharashtra","country":"India"},
                {"name":"Mumbai","latitude":1.0,"longitude":1.0,"country":"Nowhere"},{"name":"Mumbai","latitude":1.0,"longitude":1.0,"timezone":"Mars/Base","country":"Mars"}]}"""
        }
        asked.clear()
        type("Mumbai")
        has("Mumbai, Maharashtra, India")
        assertEquals(1, asked.size)
        assertTrue(asked[0], asked[0].startsWith("https://geocoding-api.open-meteo.com/v1/search?") && "name=Mumbai" in asked[0])
        // Those with no time to go by are no use.
        gone("Mumbai, Nowhere")
        gone("Mumbai, Mars")
        pick("Mumbai, Maharashtra, India")
        assertEquals(mumbai, choices.world)
    }

    @Test
    fun `a look leaves it as it is`() {
        start()
        choices.world = mumbai
        done { app.cautley.looks.save(null) }
        choices.world = Abroad.of("Tokyo, Japan", "Asia/Tokyo")
        choices.face = Face.Dial
        done { app.cautley.looks.run { wear(all.first()) } }
        assertEquals(Face.Stacked, choices.face)
        assertEquals("Tokyo", choices.world?.town)
    }
}
