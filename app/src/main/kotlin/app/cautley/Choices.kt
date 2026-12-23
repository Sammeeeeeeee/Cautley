package app.cautley

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** Everything the person can change, kept between visits. */
class Choices(context: Context) {
    private val prefs = context.getSharedPreferences("home", Context.MODE_PRIVATE)

    var homeIcons by text("homeIcons", ONE)
    var listIcons by text("listIcons", REAL)
    var events by flag("events")
    var alarm by flag("alarm")
    var music by flag("music")
    var counts by flag("counts")
    var lock by flag("lock")
    var face by pick("face", Face.entries)
    var type by pick("type", Type.entries)
    var fill by pick("fill", Fill.entries)
    var tint by pick("tint", Tint.entries)
    /** The colour picked by hand, in degrees. */
    var hue by Kept(prefs.getFloat("hue", 330f)) { prefs.edit { putFloat("hue", it) } }
    var behind by flag("behind", false)
    var seconds by pick("seconds", Seconds.entries)
    var day by pick("day", Day.entries)
    private var unseen by text("hidden", "")
    private var changed by text("icons", "")
    private var pinned by text("favourites", "")
    private var stacked by text("widgets", "")

    var favourites: List<String>
        get() = pinned.split('\n').filter(String::isNotEmpty)
        set(value) { pinned = value.joinToString("\n") }

    var hidden: Set<String>
        get() = unseen.lines().filter(String::isNotEmpty).toSet()
        set(value) { unseen = value.joinToString("\n") }

    /** The icons chosen by hand, by app. */
    var icons: Map<String, Chosen>
        get() = changed.lines().map { it.split('\t') }.filter { it.size == 3 }.associate { (app, pack, picture) -> app to Chosen(pack, picture) }
        set(value) { changed = value.entries.joinToString("\n") { (app, it) -> "$app\t${it.pack}\t${it.picture}" } }

    /** Each widget in the dock, in order, and how tall it is in dp. */
    var widgets: Map<Int, Int>
        get() = stacked.split(' ').mapNotNull { it.split(':').mapNotNull(String::toIntOrNull).takeIf { it.size == 2 } }.associate { it[0] to it[1] }
        set(value) { stacked = value.entries.joinToString(" ") { "${it.key}:${it.value}" } }

    private fun text(key: String, first: String) =
        Kept(prefs.getString(key, null) ?: first) { prefs.edit { putString(key, it) } }

    private fun flag(key: String, first: Boolean = true) = Kept(prefs.getBoolean(key, first)) { prefs.edit { putBoolean(key, it) } }

    private fun <T : Enum<T>> pick(key: String, all: List<T>) =
        Kept(prefs.getString(key, null).let { was -> all.find { it.name == was } } ?: all[0]) { prefs.edit { putString(key, it.name) } }

    private class Kept<T>(first: T, private val keep: (T) -> Unit) : ReadWriteProperty<Any?, T> {
        private var now by mutableStateOf(first)
        override fun getValue(thisRef: Any?, property: KProperty<*>) = now
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            now = value
            keep(value)
        }
    }
}
