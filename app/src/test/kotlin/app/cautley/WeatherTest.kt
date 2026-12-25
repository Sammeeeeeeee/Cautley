package app.cautley

import android.content.Intent
import android.graphics.Path
import android.os.PowerManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** One hour of what Open-Meteo says. */
class Said(val code: Int, val warm: Double = 8.0, val rain: Double = 0.0, val snow: Double = 0.0, val cloud: Int = 90, val sight: Int = 20_000, val wind: Double = 3.0, val gusts: Double = 5.0, val from: Int = 270, val damp: Int = 80)

/** A forecast from twelve hours back to a day ahead, in its own words. Before now it is [before]. */
fun forecast(now: Said, before: Said = now, at: Long = Rig.NOON): String {
    val first = at / 3_600_000 * 3600 - 11 * 3600
    val all = List(36) { if (it < 12) before else now }
    fun row(what: (Said) -> Any) = all.joinToString(",", "[", "]") { "${what(it)}" }
    return """{"latitude":51.5,"longitude":-0.1,"hourly":{"time":${List(36) { first + it * 3600L }},"temperature_2m":${row { it.warm }},"relative_humidity_2m":${row { it.damp }},
        "rain":${row { it.rain }},"showers":${row { 0 }},"snowfall":${row { it.snow }},"weather_code":${row { it.code }},"cloud_cover":${row { it.cloud }},"visibility":${row { it.sight }},
        "wind_speed_10m":${row { it.wind }},"wind_gusts_10m":${row { it.gusts }},"wind_direction_10m":${row { it.from }}}}"""
}

class WeatherTest : Rig() {
    private val air get() = own<Visit>("visit").air
    private val asked = mutableListOf<String>()
    private var says = forecast(Said(3))
    private val usual = Forecast.ask

    @Before fun listen() { Forecast.ask = { synchronized(asked) { asked += it }; says } }
    @After fun hush() { Forecast.ask = usual }

    private fun press(text: String) {
        rule.onNode(hasText(text) and hasClickAction()).performScrollTo().performClick()
        settle()
    }

    private fun answer(text: String) {
        rule.onNode(hasText(text) and hasClickAction()).performClick()
        settle()
    }

    private fun settings() {
        start()
        rule.onRoot().performTouchInput { longClick(Offset(centerX, height * .15f)) }
        settle()
    }

    private fun outside(what: String, only: Set<Element> = Element.entries.toSet()) {
        says = what
        asked.clear()
        choices.weather = true
        rule.waitUntil(20_000) { settle(); air.now == app.cautley.forecast.hours.weather(own<Visit>("visit").now / 1000)?.only(only) }
    }

    @Test
    fun `snow lies on the clock and the dock`() {
        start()
        hang(Wall.entries.first())
        val clear = clock()
        shot("weather-none")
        outside(forecast(Said(75, -2.0, snow = 3.0, sight = 900, wind = 2.5, gusts = 5.0)))
        shot("weather-snow")
        assertTrue(differ(clear, clock()) > 4000)
    }

    /** Every kind there is, from a little to a lot. */
    @Test
    fun `every weather looks its own way`() {
        start()
        hang(Wall.entries.first())
        val clear = clock()
        val all = listOf(
            "drizzle" to Said(51, rain = .2), "drizzle-dense" to Said(55, rain = 1.0), "rain-slight" to Said(61, rain = .6), "rain-heavy" to Said(65, rain = 9.0, wind = 7.0, gusts = 13.0), "rain-violent" to Said(82, rain = 40.0, wind = 12.0, gusts = 22.0),
            "ice" to Said(67, warm = -1.0, rain = 4.0), "snow-light" to Said(71, warm = -1.0, snow = .1), "blizzard" to Said(75, warm = -4.0, snow = 5.0, wind = 15.0, gusts = 25.0, sight = 200), "grains" to Said(77, warm = -3.0, snow = .1),
            "hail" to Said(99, warm = 12.0, rain = 8.0), "thunder" to Said(97, warm = 18.0, rain = 12.0), "fog" to Said(45, sight = 120), "frost" to Said(0, warm = -6.0, cloud = 0, damp = 95), "clouds" to Said(3, cloud = 100), "gale" to Said(1, cloud = 20, wind = 20.0, gusts = 30.0),
        )
        for ((i, one) in all.withIndex()) {
            choices.place = "Here\t51.5\t${i / 10f}"
            outside(forecast(one.second))
            air.time = if ("thunder" in one.first) 42.48 else 42.0
            settle()
            shot("weather-${one.first}")
            assertTrue(one.first, differ(clear, clock()) > 300)
        }
    }

    @Test
    fun `nothing goes to the internet before somebody allows it`() {
        settings()
        shot("weather-room-off")
        rule.onNode(hasText("Weather options")).assertIsNotEnabled()
        press("Weather")
        rule.onNode(hasText("Let Cautley use the internet?")).assertIsDisplayed()
        shot("weather-asks")
        assertFalse(choices.weather)
        answer("Don’t allow")
        assertFalse(choices.weather)
        done { app.cautley.forecast.look(NOON) }
        assertEquals(emptyList<Town>(), done { app.cautley.forecast.find("Leeds") })
        assertEquals(emptyList<String>(), asked)

        press("Weather")
        answer("Allow")
        assertTrue(choices.weather)
        rule.waitUntil(20_000) { settle(); app.cautley.forecast.hours.isNotEmpty() }
        shot("weather-room-on")
        // The city of the time zone, to a hundredth of a degree, and nothing about who asks.
        assertEquals(1, asked.size)
        assertTrue(asked[0], asked[0].startsWith("https://api.open-meteo.com/v1/forecast?latitude=51.50&longitude=-0.10&hourly="))
        press("Weather options")
        shot("weather-room")
        rule.onNode(hasText("Overcast, 8°C")).assertIsDisplayed()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        settle()

        press("Weather")
        assertFalse(choices.weather)
        rule.waitUntil(20_000) { settle(); app.cautley.forecast.hours.isEmpty() }
        assertFalse(File(app.cacheDir, "weather.json").exists())
        assertEquals(1, asked.size)

        // It has been allowed, so it only has to be asked for once.
        press("Weather")
        assertTrue(choices.weather)
    }

    @Test
    fun `it asks once an hour, and keeps what it was told`() {
        start()
        outside(forecast(Said(3)))
        val forecast = app.cautley.forecast
        done { forecast.look(System.currentTimeMillis()) }
        assertEquals(1, asked.size)
        done { forecast.look(System.currentTimeMillis() + 3_600_000) }
        assertEquals(2, asked.size)
        // Without a connection the old one stays, and it waits a while before it tries again.
        Forecast.ask = { synchronized(asked) { asked += it }; throw IOException() }
        done { forecast.look(System.currentTimeMillis() + 7_200_000) }
        done { forecast.look(System.currentTimeMillis() + 7_260_000) }
        assertEquals(3, asked.size)
        assertEquals(36, forecast.hours.size)
        done { forecast.look(System.currentTimeMillis() + 8_100_000) }
        assertEquals(4, asked.size)
        // It is still there for the next home screen.
        val next = Forecast(app, choices)
        done { next.look(System.currentTimeMillis() + 3_700_000) }
        assertEquals(4, asked.size)
        assertEquals(36, next.hours.size)
    }

    @Test
    fun `another town can be typed`() {
        choices.weather = true
        settings()
        press("Weather options")
        Forecast.ask = {
            synchronized(asked) { asked += it }
            if ("geocoding" in it) """{"results":[{"name":"Leeds","latitude":53.79648,"longitude":-1.54785,"admin1":"England","country":"United Kingdom"}]}""" else says
        }
        rule.onNode(hasContentDescription("Town")).performTextReplacement("Leeds")
        rule.waitUntil(20_000) { settle(); asked.any { "geocoding" in it } }
        settle()
        press("Leeds, England, United Kingdom")
        assertEquals(Town("Leeds, England, United Kingdom", 53.79648, -1.54785), choices.somewhere)
        rule.waitUntil(20_000) { settle(); asked.any { "latitude=53.80&longitude=-1.55" in it } }
    }

    @Test
    fun `what is left out stays away`() {
        start()
        val storm = Weather(cloud = 1f, rain = 1f, wet = 1f, hail = 1f, thunder = 1f, wind = 9f, gusts = 20f)
        assertEquals(storm, storm.only(Element.entries.toSet()))
        assertEquals(Weather(cloud = 1f, hail = 1f), storm.only(setOf(Element.Clouds, Element.Hail)))
        choices.kinds = choices.kinds - Element.Lightning
        outside(forecast(Said(99, rain = 5.0)), Element.entries.toSet() - Element.Lightning)
        assertEquals(0f, air.now.thunder)
        assertEquals(1f, air.now.hail)
    }

    @Test
    fun `the more there is outside, the more there is here`() {
        fun now(said: Said, before: Said = said) = Forecast.hours(forecast(said, before)).weather(NOON / 1000)!!
        fun rises(what: List<Float>) = assertTrue("$what", what.zipWithNext().all { (less, more) -> less < more } && what.all { it in 0f..1f })
        rises(listOf(.2, 1.0, 3.0, 8.0, 20.0, 45.0).map { now(Said(61, rain = it)).rain })
        rises(listOf(.3, .8, 1.6, 3.0, 5.0).map { now(Said(71, warm = -2.0, snow = it)).snow })
        rises(listOf(800, 400, 200, 60).map { now(Said(45, sight = it)).fog })
        rises(listOf(-1.0, -3.0, -6.0).map { now(Said(0, warm = it, damp = 95)).frost })
        rises(listOf(61, 63, 65).map { now(Said(it)).rain })
        rises(listOf(95, 96, 97, 99).map { now(Said(it)).thunder })
        // It comes from the west, so it goes to the right.
        assertTrue(now(Said(61, wind = 8.0, from = 270)).wind > 0)
        assertTrue(now(Said(61, wind = 8.0, from = 90)).wind < 0)
        // What fell in the night lies there still, unless it has got warm.
        val night = Said(75, warm = -3.0, snow = 2.0)
        assertTrue(now(Said(0, warm = -2.0), night).lying > .9f)
        assertTrue(now(Said(0, warm = 9.0), Said(0, warm = 9.0)).lying == 0f)
        assertEquals(0f, now(Said(3)).run { rain + drizzle + snow + hail + thunder + fog + frost + ice })
        assertNull(Forecast.hours(forecast(Said(3))).weather(NOON / 1000 + 48 * 3600))
        assertNull(emptyList<Hour>().weather(NOON / 1000))
        // Not every model says all of it.
        assertEquals(1, Forecast.hours("""{"hourly":{"time":[5],"weather_code":[null],"snowfall":[null]}}""").size)
    }

    @Test
    fun `other apps and shared looks have no say in it`() {
        start()
        choices.place = "Leeds\t53.8\t-1.55"
        assertTrue("place" in choices.keys)
        done { app.cautley.looks.save(look()) }
        val written = app.filesDir.walk().filter { it.isFile }.filter { it.name == "choices" || it.length() < 100_000 }.map { runCatching { it.readText() }.getOrDefault("") }
        assertTrue(written.any { "face=" in it })
        assertTrue(written.none { "53.8" in it })
    }

    @Test
    fun `it moves only while it is worth it`() {
        start()
        outside(forecast(Said(73, warm = -1.0, snow = 1.0)))
        rule.mainClock.autoAdvance = false
        fun moved(): Boolean {
            fun go() = repeat(40) {
                rule.mainClock.advanceTimeBy(16)
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
            }
            go()
            val was = air.time
            go()
            return air.time > was
        }
        assertTrue(moved())
        fun save(on: Boolean) {
            shadowOf(app.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(on)
            app.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
            ShadowLooper.idleMainLooper()
        }
        save(true)
        assertFalse(moved())
        save(false)
        assertTrue(moved())
        val visit = own<Visit>("visit")
        rule.runOnUiThread { visit.covered = true }
        assertFalse(moved())
        rule.runOnUiThread { visit.covered = false }
        assertTrue(moved())
        choices.weather = false
        repeat(6) { moved() }
        assertFalse(moved())
        rule.mainClock.autoAdvance = true
    }

    /** A gate: two posts and a beam, 100 dp wide and 60 high, the beam 20. */
    private val gate get() = Edges.of(Path().apply {
        addRect(0f, 0f, 300f, 60f, Path.Direction.CW)
        addRect(0f, 60f, 60f, 180f, Path.Direction.CW)
        addRect(240f, 60f, 300f, 180f, Path.Direction.CW)
    }, 3f)

    @Test
    fun `it lands on what faces up and hangs from what faces down`() {
        val edges = gate
        assertEquals(1, edges.up.size)
        assertEquals(0f, edges.up[0].at(50f), 1f)
        assertEquals(100f, edges.up[0].long, 3f)
        // Under the beam, and under each post.
        assertEquals(listOf(20f, 60f, 60f), edges.down.map { it.at(it.long / 2) }.sorted().map { (it / 10).roundToInt() * 10f })
        val edge = Edge(edges, 40f, 200f, by = 2f)
        assertEquals(200f, edge.sky(140f), 2f)
        assertTrue(edge.sky(20f).isNaN() && edge.sky(260f).isNaN())
        // Not there yet, straight down, and past it on the slant, which met it further left.
        assertTrue(edge.hit(140f, 190f, 0f).isNaN())
        assertEquals(200f, edge.hit(140f, 260f, 0f), 2f)
        assertEquals(200f, edge.hit(260f, 260f, 1f), 2f)
        assertTrue(edge.hit(60f, 260f, 1f).isNaN())
    }

    @Test
    fun `every clock and everything with it is in the way`() {
        start()
        outside(forecast(Said(65, rain = 6.0)))
        choices.day = Day.Week
        choices.seconds = Seconds.Tape
        for (face in Face.entries) {
            choices.face = face
            settle()
            look()
            val hits = air.hits.front(app.resources.displayMetrics.density)
            assertTrue("$face", air.hits.clock.any { it.edges.long > 20 })
            // The alarm, its bell, and lunch at least.
            assertTrue("$face ${air.hits.words.size} ${hits.size} ${air.hits.clock.size}", air.hits.words.size >= 3 && hits.size >= air.hits.clock.size + 3)
            assertTrue("$face", hits.all { it.edges.up.isNotEmpty() && it.top in 0f..780f })
        }
        choices.face = Face.Line
        settle()
        look()
        // Four digits, the disc of the second, that of today, and letters.
        assertTrue("${air.hits.clock.size}", air.hits.clock.size > 12)
    }
}
