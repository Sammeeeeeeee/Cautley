package app.cautley

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** Everything the person can change, kept between visits. */
class Choices(context: Context) {
    private val prefs = context.getSharedPreferences("home", Context.MODE_PRIVATE)

    init {
        if ("guided" !in prefs) prefs.edit { putBoolean("guided", prefs.all.isNotEmpty()) }
    }

    /** Whether they know their way about. Whoever has used the launcher before does. */
    var guided by flag("guided")
    var homeIcons by text("homeIcons", ONE)
    var listIcons by text("listIcons", REAL)
    var events by flag("events")
    var alarm by flag("alarm")
    var music by flag("music")
    var counts by flag("counts")
    var lock by flag("lock")
    var blinds by flag("blinds", false)
    var shade by pick("shade", Shade.entries)
    var face by pick("face", Face.entries)
    var type by pick("type", Type.entries)
    var fill by pick("fill", Fill.entries)
    var tint by pick("tint", Tint.entries)
    /** The colour picked by hand, in degrees. */
    var hue by Kept(prefs.getFloat("hue", 330f)) { prefs.edit { putFloat("hue", it) } }
    var behind by flag("behind", false)
    var seconds by pick("seconds", Seconds.entries)
    var day by pick("day", Day.entries)
    var favourites by text("favourites", { it.split('\n').filter(String::isNotEmpty) }) { it.joinToString("\n") }
    var hidden by text("hidden", { it.lines().filter(String::isNotEmpty).toSet() }) { it.joinToString("\n") }

    /** The icons chosen by hand, by app. */
    var icons by text("icons", { all ->
        all.lines().map { it.split('\t') }.filter { it.size == 3 }.associate { (app, pack, picture) -> app to Chosen(pack, picture) }
    }) { it.entries.joinToString("\n") { (app, icon) -> "$app\t${icon.pack}\t${icon.picture}" } }

    /** Each widget in the dock, in order, and how tall it is in dp. */
    var widgets by text("widgets", { all ->
        all.split(' ').mapNotNull { it.split(':').mapNotNull(String::toIntOrNull).takeIf { it.size == 2 } }.associate { it[0] to it[1] }
    }) { it.entries.joinToString(" ") { (id, tall) -> "$id:$tall" } }

    private fun text(key: String, first: String) = Kept(prefs.getString(key, null) ?: first) { prefs.edit { putString(key, it) } }

    /** Read once and kept as what it means: these are asked for in every frame. */
    private fun <T> text(key: String, read: (String) -> T, write: (T) -> String) =
        Kept(read(prefs.getString(key, null).orEmpty())) { prefs.edit { putString(key, write(it)) } }

    private fun flag(key: String, first: Boolean = true) = Kept(prefs.getBoolean(key, first)) { prefs.edit { putBoolean(key, it) } }

    private fun <T : Enum<T>> pick(key: String, all: List<T>) =
        Kept(prefs.getString(key, null).let { was -> all.find { it.name == was } } ?: all[0]) { prefs.edit { putString(key, it.name) } }

    private class Kept<T>(first: T, private val keep: (T) -> Unit) : ReadWriteProperty<Any?, T> {
        // Two maps in a different order are equal, but not the same.
        private var now by mutableStateOf(first, referentialEqualityPolicy())
        override fun getValue(thisRef: Any?, property: KProperty<*>) = now
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            now = value
            keep(value)
        }
    }
}
