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

    var homeIcons by text("homeIcons", ONE)
    var listIcons by text("listIcons", REAL)
    var events by flag("events")
    var alarm by flag("alarm")
    var music by flag("music")
    var counts by flag("counts")
    var lock by flag("lock")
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

    private fun flag(key: String) = Kept(prefs.getBoolean(key, true)) { prefs.edit { putBoolean(key, it) } }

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
