package app.cautley

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.HttpsURLConnection
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin

/** What can come down or go by. Each can be left out. */
enum class Element(val says: String) {
    Clouds("Clouds"), Fog("Fog"), Rain("Rain"), Ice("Freezing rain"), Snow("Snow"), Hail("Hail"), Lightning("Lightning"), Wind("Wind"), Frost("Frost")
}

/** What the weather does to the home screen. All of it is from 0 to 1, but for the wind. */
@Immutable
data class Weather(
    val cloud: Float = 0f, val fog: Float = 0f, val drizzle: Float = 0f, val rain: Float = 0f, val ice: Float = 0f,
    val snow: Float = 0f, val grains: Float = 0f, val hail: Float = 0f, val thunder: Float = 0f, val frost: Float = 0f,
    /** How much snow lies where it fell, and how wet everything is. */
    val lying: Float = 0f, val wet: Float = 0f,
    /** In metres a second, to the right or, below 0, to the left. */
    val wind: Float = 0f, val gusts: Float = 0f,
) {
    val falls get() = drizzle + rain + snow + grains + hail > 0
    val touches get() = falls || lying + frost + ice + wet > 0
    /** How hard it blows with nothing in it to show that: from a strong breeze to a storm. */
    val blows get() = ((max(abs(wind), gusts * .7f) - 9) / 14).coerceIn(0f, 1f)
    val moves get() = falls || cloud > 0 || fog > 0 || thunder > 0 || wet > 0 || blows > 0

    fun only(kinds: Set<Element>): Weather {
        fun Float.of(kind: Element) = if (kind in kinds) this else 0f
        // Freezing rain is rain as long as it falls.
        return Weather(
            cloud.of(Element.Clouds), fog.of(Element.Fog), drizzle.of(Element.Rain), rain.of(Element.Rain), ice.of(Element.Ice), snow.of(Element.Snow), grains.of(Element.Snow),
            hail.of(Element.Hail), thunder.of(Element.Lightning), frost.of(Element.Frost), lying.of(Element.Snow), wet.of(Element.Rain), wind.of(Element.Wind), gusts.of(Element.Wind),
        )
    }

    fun towards(to: Weather, t: Float): Weather {
        fun mix(from: Float, to: Float) = from + (to - from) * t
        return Weather(
            mix(cloud, to.cloud), mix(fog, to.fog), mix(drizzle, to.drizzle), mix(rain, to.rain), mix(ice, to.ice), mix(snow, to.snow), mix(grains, to.grains),
            mix(hail, to.hail), mix(thunder, to.thunder), mix(frost, to.frost), mix(lying, to.lying), mix(wet, to.wet), mix(wind, to.wind), mix(gusts, to.gusts),
        )
    }
}

/** One hour of a forecast. What comes down is what came in the hour before [at], in seconds since 1970; all else is as it is right then. */
class Hour(
    val at: Long, val code: Int, val warm: Float, val damp: Float,
    /** Millimetres of rain, and centimetres of snow. */
    val rain: Float, val snow: Float,
    /** In percent, and in metres. */
    val cloud: Float, val sight: Float,
    /** Metres a second, and the degrees it comes from. */
    val wind: Float, val gusts: Float, val from: Float,
)

/** From nothing to as much as there ever is. Twice as much never looks like twice as much. */
private fun Float.of(most: Float, fine: Float) = (ln(1 + coerceAtLeast(0f) * fine) / ln(1 + most * fine)).coerceIn(0f, 1f)

/**
 * What it does [now], in seconds since 1970, or null if the forecast does not say.
 * The code says what it is, by https://open-meteo.com/en/docs, and at least how much. The measure says how much more.
 */
fun List<Hour>.weather(now: Long): Weather? {
    val next = indexOfFirst { it.at >= now }
    if (next < 1) return null
    val was = this[next - 1]
    val it = this[next]
    if (it.at - was.at > 3600) return null
    val t = (now - was.at) / 3600f
    fun mix(what: Hour.() -> Float) = was.what() + (it.what() - was.what()) * t
    val code = it.code
    /** What stands behind [codes] is how much it is at the least. */
    fun least(vararg codes: Pair<Int, Float>) = codes.find { it.first == code }?.second ?: 0f

    val drizzles = code in 51..57
    val rain = it.rain.of(50f, 2f)
    val snow = it.snow.of(5f, 4f)
    val grains = least(77 to .5f)
    val thunder = least(95 to .45f, 96 to .6f, 97 to .85f, 99 to 1f)
    val falls = if (drizzles) 0f else max(rain, least(61 to .15f, 63 to .4f, 65 to .7f, 66 to .2f, 67 to .6f, 80 to .2f, 81 to .45f, 82 to .85f, 95 to .4f, 96 to .45f, 97 to .7f, 99 to .7f))
    val drizzle = if (drizzles) max(rain, least(51 to .25f, 53 to .55f, 55 to .9f, 56 to .3f, 57 to .8f)) else 0f
    val flakes = if (grains > 0) 0f else max(snow, least(71 to .15f, 73 to .4f, 75 to .7f, 85 to .25f, 86 to .7f))
    val ice = least(56 to .25f, 57 to .5f, 66 to .55f, 67 to 1f)

    // Snow stays until it is warm enough, and rain washes it away.
    var lies = 0f
    for (hour in take(next)) lies = lies.after(hour, 1f)
    lies = lies.after(it, t)

    val nearest = if (t < .5f) was else it
    val sight = mix { sight }
    val dense = 1 - (ln(sight.coerceAtLeast(50f) / 50) / ln(40f)).coerceIn(0f, 1f)
    val fog = if (nearest.code == 45 || nearest.code == 48) max(dense, .4f) else dense * if (falls + drizzle + flakes + grains > 0) .4f else 1f
    val warm = mix { warm }
    val dry = falls + drizzle + flakes + grains == 0f
    val rime = if (warm < 0 && dry) (-warm / 7).coerceIn(.15f, 1f) * ((mix { damp } - 72) / 20).coerceIn(0f, 1f) else 0f
    val across = -sin(it.from * PI.toFloat() / 180)
    return Weather(
        cloud = ((mix { cloud } - 25) / 75).coerceIn(0f, 1f), fog = fog, drizzle = drizzle, rain = falls, ice = ice, snow = flakes, grains = grains,
        hail = least(96 to .4f, 99 to 1f), thunder = thunder, frost = if (nearest.code == 48) max(rime, .7f) else rime,
        lying = lies.of(8f, 1.2f), wet = max(max(falls, drizzle * .6f), (was.rain.of(50f, 2f) * (1 - t) * .7f)),
        // Seen from the front it still blows a little to one side.
        wind = mix { wind } * (if (across < 0) -1 else 1) * max(abs(across), .35f), gusts = mix { gusts },
    )
}

/** So many centimetres of snow, after this much of an [hour]. */
private fun Float.after(hour: Hour, part: Float): Float {
    val melts = (hour.warm - .3f).coerceAtLeast(0f) * .16f + hour.rain * .25f
    return this * (1 - melts * part).coerceAtLeast(0f) + hour.snow * part
}

/** Somewhere on earth that has a name. */
data class Town(val name: String, val north: Double, val east: Double) {
    override fun toString() = "$name\t$north\t$east"

    companion object {
        fun of(said: String): Town? {
            val (name, north, east) = said.split('\t').takeIf { it.size == 3 } ?: return null
            return Town(name, north.toDoubleOrNull() ?: return null, east.toDoubleOrNull() ?: return null)
        }

        /** The city that the phone's time zone is named after. It takes no permission to know that. */
        fun usual(context: Context) = TimeZone.getDefault().id.let { zone -> context.city(zone)?.let { (north, east) -> Town(called(zone), north, east) } }
    }
}

val Choices.somewhere get() = Town.of(place)

/** It only uses the internet while the weather is switched on or somebody types the name of a town. Besides it, only the search does. */
class Forecast(private val context: Context, private val choices: Choices) {
    private val file = File(context.cacheDir, "weather.json")
    private val turn = Mutex()
    /** When it was last asked for, whatever came of it. */
    private var asked = 0L
    private var where: Town? = null
    var hours by mutableStateOf(emptyList<Hour>())
        private set

    fun place() = choices.somewhere ?: Town.usual(context)

    /** Asks for the next day if what there is has got old. If that fails, the old one goes on for as long as it reaches. */
    suspend fun look(now: Long) = turn.withLock {
        if (!choices.weather) return@withLock forget()
        val place = place() ?: return@withLock
        if (place != where) {
            where = place
            asked = 0
            hours = withContext(Dispatchers.IO) { kept(place) }.orEmpty()
        }
        val old = now - asked
        if (old in 0 until AGE) return@withLock
        val said = withContext(Dispatchers.IO) { runCatching { ask(address(place)).also { hours(it) } } }
        // Whoever has switched it off meanwhile wants none of it.
        if (!choices.weather) return@withLock forget()
        // With no luck it waits a while, too, or it would ask at every turn.
        asked = if (said.isSuccess) now else now - AGE + PATIENCE
        said.onSuccess {
            hours = hours(it)
            withContext(Dispatchers.IO) { runCatching { file.writeText(JSONObject().put("place", "$place").put("at", now).put("said", it).toString()) } }
        }
    }

    private fun forget() {
        where = null
        hours = emptyList()
        file.delete()
    }

    private fun kept(place: Town) = runCatching {
        val all = JSONObject(file.readText())
        if (all.getString("place") != "$place") return@runCatching null
        hours(all.getString("said")).also { asked = all.getLong("at") }
    }.getOrNull()

    /** Places with this [name], the likeliest first, or null if there is no way to know. */
    suspend fun find(name: String) = find(name) { says, it -> Town(says, it.getDouble("latitude"), it.getDouble("longitude")) }

    /** The same, for the time there. */
    suspend fun abroad(name: String) = find(name) { says, it -> Abroad.of(says, it.optString("timezone")) }

    private suspend fun <T : Any> find(name: String, read: (String, JSONObject) -> T?): List<T>? = withContext(Dispatchers.IO) {
        if (name.isBlank()) return@withContext emptyList()
        runCatching {
            val all = JSONObject(ask("$NAMES?count=5&language=${Locale.getDefault().language}&name=${URLEncoder.encode(name.trim(), "UTF-8")}")).optJSONArray("results") ?: JSONArray()
            List(all.length()) { all.getJSONObject(it) }.mapNotNull {
                val more = listOf("admin1", "country").map { key -> it.optString(key) }.filter(String::isNotEmpty)
                read((listOf(it.getString("name")) + more).distinct().joinToString(), it)
            }
        }.getOrNull()
    }

    companion object {
        private const val AGE = 3_600_000L
        private const val PATIENCE = 900_000L
        const val SOURCE = "https://open-meteo.com/"
        private const val NAMES = "https://geocoding-api.open-meteo.com/v1/search"
        private const val WANTED = "temperature_2m,relative_humidity_2m,rain,showers,snowfall,weather_code,cloud_cover,visibility,wind_speed_10m,wind_gusts_10m,wind_direction_10m"

        /** Half a day back, to know what lies there still, and a day ahead. It says no more of the place than a town. */
        fun address(place: Town) = String.format(
            Locale.ROOT, "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f&hourly=$WANTED&past_hours=12&forecast_hours=24&timeformat=unixtime&wind_speed_unit=ms", place.north, place.east,
        )

        /** How it gets an answer from the internet. A test has its own. */
        var ask: (String) -> String = ::fetch

        private fun fetch(address: String): String {
            val line = URL(address).openConnection() as HttpsURLConnection
            try {
                line.connectTimeout = 10_000
                line.readTimeout = 10_000
                line.useCaches = false
                // Left alone, Android says which phone this is.
                line.setRequestProperty("User-Agent", "Android")
                if (line.responseCode != 200) throw IOException("${line.responseCode}")
                return line.inputStream.bufferedReader().use { it.readText() }
            } finally {
                line.disconnect()
            }
        }

        /** Not every model says everything. What is missing is what it usually is. */
        fun hours(said: String): List<Hour> {
            val all = JSONObject(said).getJSONObject("hourly")
            val times = all.getJSONArray("time")
            fun of(name: String, i: Int, usual: Float) = all.optJSONArray(name)?.takeIf { !it.isNull(i) }?.optDouble(i)?.toFloat()?.takeIf(Float::isFinite) ?: usual
            return List(times.length()) { i ->
                Hour(
                    times.getLong(i), of("weather_code", i, 0f).toInt(), of("temperature_2m", i, 10f), of("relative_humidity_2m", i, 60f),
                    of("rain", i, 0f) + of("showers", i, 0f), of("snowfall", i, 0f), of("cloud_cover", i, 0f), of("visibility", i, 20_000f),
                    of("wind_speed_10m", i, 0f), of("wind_gusts_10m", i, 0f), of("wind_direction_10m", i, 270f),
                )
            }.also { if (it.isEmpty()) throw IOException("nothing") }
        }
    }
}
