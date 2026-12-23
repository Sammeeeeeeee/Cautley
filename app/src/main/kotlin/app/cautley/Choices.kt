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

    private fun flag(key: String) = Kept(prefs.getBoolean(key, true)) { prefs.edit { putBoolean(key, it) } }

    private class Kept<T>(first: T, private val keep: (T) -> Unit) : ReadWriteProperty<Any?, T> {
        private var now by mutableStateOf(first)
        override fun getValue(thisRef: Any?, property: KProperty<*>) = now
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            now = value
            keep(value)
        }
    }
}
