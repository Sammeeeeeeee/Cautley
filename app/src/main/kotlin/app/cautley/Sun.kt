package app.cautley

import android.content.Context
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/**
 * When the sun rises and sets, in minutes after midnight UTC, by NOAA's short formulas:
 * https://gml.noaa.gov/grad/solcalc/solareqns.PDF
 * Near the poles it can stay up, or down, all day: then both are noon, twelve hours either side of it or not at all.
 */
fun daylight(day: Int, latitude: Double, longitude: Double): ClosedFloatingPointRange<Double> {
    val year = 2 * PI / 365 * (day - 1)
    val ahead = 229.18 * (.000075 + .001868 * cos(year) - .032077 * sin(year) - .014615 * cos(2 * year) - .040849 * sin(2 * year))
    val tilt = .006918 - .399912 * cos(year) + .070257 * sin(year) - .006758 * cos(2 * year) + .000907 * sin(2 * year) -
        .002697 * cos(3 * year) + .00148 * sin(3 * year)
    val north = latitude * PI / 180
    // The edge of the sun shows a little before its middle would, and the air bends it higher.
    val half = acos((cos(90.833 * PI / 180) / (cos(north) * cos(tilt)) - tan(north) * tan(tilt)).coerceIn(-1.0, 1.0)) * 180 / PI
    val noon = 720 - 4 * longitude - ahead
    return noon - 4 * half..noon + 4 * half
}

/** Where the city is that a time zone is named after. */
fun Context.city(zone: String) = resources.openRawResource(R.raw.places).bufferedReader().useLines { all -> all.find { it.startsWith("$zone ") } }
    ?.split(' ')?.let { (_, north, east) -> north.toDouble() to east.toDouble() }

/** What that city is called. */
fun called(zone: String) = zone.substringAfterLast('/').replace('_', ' ')

/** The sun over the town chosen for the weather, or else the city that the phone's time zone is named after. Close enough, and it asks for no permission. */
class Sky(private val context: Context, private val choices: Choices) {
    private var zone = ""
    private var place: Pair<Double, Double>? = null

    fun at(now: Long): Pair<Boolean, Float> {
        val here = TimeZone.getDefault()
        if (here.id != zone) {
            zone = here.id
            place = context.city(zone)
        }
        val (north, east) = choices.somewhere?.let { it.north to it.east } ?: place ?: (40.0 to here.rawOffset / 240_000.0)
        return sky(now / 60_000.0, north, east)
    }
}

/** Whether the sun is up at [now], in minutes since 1970, and how far it, or else the night, is on its way. */
fun sky(now: Double, latitude: Double, longitude: Double): Pair<Boolean, Float> {
    val today = floor(now / DAY)
    // A day here can begin yesterday or tomorrow in London.
    val days = (-2..2).map {
        val start = (today + it) * DAY
        val number = (((today + it) % 365.2425 + 365.2425) % 365.2425).toInt() + 1
        daylight(number, latitude, longitude).run { start + this.start..start + endInclusive }
    }
    days.find { now in it }?.let { return true to ((now - it.start) / (it.endInclusive - it.start)).toFloat() }
    val set = days.last { it.endInclusive < now }.endInclusive
    val rise = days.first { it.start > now }.start
    return false to ((now - set) / (rise - set)).toFloat()
}

private const val DAY = 1440.0
