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
    private class Way(val read: () -> String, val write: (String) -> Unit)
    /** To what can be said in a word, by name. */
    private val ways = HashMap<String, Way>()

    init {
        if ("guided" !in prefs) prefs.edit { putBoolean("guided", prefs.all.isNotEmpty()) }
    }

    /** Whether they know their way about. Whoever has used the launcher before does. */
    var guided by flag("guided")
    /** Whether they have been through what Android has to allow. */
    var asked by flag("asked", false)
    var homeIcons by text("homeIcons", ONE)
    var listIcons by text("listIcons", REAL)
    var events by flag("events")
    var tasks by flag("tasks")
    var alarm by flag("alarm")
    var live by flag("live")
    var music by flag("music")
    var counts by flag("counts")
    var blinds by flag("blinds", false)
    /** Whether the dock has the apps that are likeliest to be opened next. */
    var suggests by flag("suggests", false)
    /** From when on what was opened counts for that, or 0 if it was never wanted. */
    var since by Kept(prefs.getLong("since", 0)) { prefs.edit { putLong("since", it) } }
    /** Whether what is likely to be done next stands above the search bar. */
    var errands by flag("errands", false)
    /** Whether the search finds more than apps, for which it may ask the internet. */
    var smart by flag("smart", false)
    var shade by pick("shade", Shade.entries)
    var face by pick("face", Face.entries)
    var type by pick("type", Type.entries)
    var fill by pick("fill", Fill.entries)
    var tint by pick("tint", Tint.entries)
    /** The colour picked by hand, in degrees. */
    var hue by Kept(prefs.getFloat("hue", 330f)) { prefs.edit { putFloat("hue", it) } }
        .by("hue") { it.toFloatOrNull()?.takeIf(Float::isFinite)?.mod(360f) }
    var behind by flag("behind", false)
    /** How much of the clock what is in front of it may hide: from 0 to 1, with .5 as much as usual. */
    var hides by Kept(prefs.getFloat("hides", .5f)) { prefs.edit { putFloat("hides", it) } }
        .by("hides") { it.toFloatOrNull()?.takeIf { it in 0f..1f } }
    /** How much what is behind it is blurred. */
    var blur by Kept(prefs.getInt("blur", 0)) { prefs.edit { putInt("blur", it) } }
        .by("blur") { it.toIntOrNull()?.takeIf { it in 0..BLURS } }
    var seconds by pick("seconds", Seconds.entries)
    var day by pick("day", Day.entries)
    /** Whether the digits do something when an hour begins, and which hour was the last that began. Only 0.8 had a switch for it, and who turned it off there still has it off. */
    var hourly by flag("hourly")
    /** Whether the photo stands in the light of the sun outside, and of the clock after dark. */
    var sun by flag("sun", false)
    /** Whether the photo has depth when the phone is tilted. */
    var tilt by flag("tilt", false)
    /** Whether the weather shows, for which Cautley uses the internet, what of it, and where. */
    var weather by flag("weather", false)
    var kinds by text("kinds", { all -> Element.entries.filter { it.name in all.split(' ') }.toSet() }, Element.entries.joinToString(" ")) { some -> Element.entries.filter(some::contains).joinToString(" ") }
    var place by text("place", "")
    /** The town whose time stands with the clock. */
    var world by text("world", Abroad::of) { it?.toString().orEmpty() }
    var hour by Kept(prefs.getInt("hour", 0)) { prefs.edit { putInt("hour", it) } }
    var favourites by text("favourites", { it.split('\n').filter(String::isNotEmpty) }) { it.joinToString("\n") }
    /** Where to take what is typed, when it is no app. */
    var elsewhere by text("elsewhere", { it.split('\n').filter(String::isNotEmpty) }, "$USUAL\n$CLAUDE") { it.joinToString("\n") }
    var hidden by text("hidden", { it.lines().filter(String::isNotEmpty).toSet() }) { it.joinToString("\n") }

    /** The icons chosen by hand, by app. */
    var icons by text("icons", { all ->
        all.lines().map { it.split('\t') }.filter { it.size == 3 }.associate { (app, pack, picture) -> app to Chosen(pack, picture) }
    }) { it.entries.joinToString("\n") { (app, icon) -> "$app\t${icon.pack}\t${icon.picture}" } }

    /** Each widget in the dock, in order, and how tall it is in dp. */
    var widgets by stack("widgets")
    /** Those Android turned out not to have. After a move to another phone it may only say later what their numbers are now. */
    var lost by stack("lost")

    /** Whether other apps may change any of this. */
    var others by flag("others", false)

    /** How the clock stood before a wallpaper was tried on, for as long as that goes on. */
    private var before by Kept(prefs.getString("before", null) ?: "") { prefs.edit { putString("before", it) } }
    fun attempt() { if (before.isEmpty()) before = "$hides $behind" }

    /** The trial is over. What came with a wallpaper only stays if that is [kept]. */
    fun settle(kept: Boolean) {
        if (!kept && before.isNotEmpty()) before.split(' ').let { (far, back) ->
            hides = far.toFloat()
            behind = back.toBoolean()
        }
        before = ""
    }

    val keys: Set<String> get() = ways.keys
    operator fun get(key: String) = ways[key]?.read()
    /** Does nothing if there is no such choice, or if [said] is none of its answers. */
    operator fun set(key: String, said: String) = ways[key]?.write(said) ?: Unit

    private fun text(key: String, first: String) = Kept(prefs.getString(key, null) ?: first) { prefs.edit { putString(key, it) } }.by(key) { it }

    /** Whether the dock [suggests] apps from now on. The first time it starts with what Android remembers. After that, what was opened while it was off is left out. */
    fun suggest(on: Boolean) {
        if (on && !suggests) since = if (since == 0L) 1 else System.currentTimeMillis()
        suggests = on
    }

    /** Read once and kept as what it means: these are asked for in every frame. */
    private fun <T> text(key: String, read: (String) -> T, first: String = "", write: (T) -> String) =
        Kept(read(prefs.getString(key, null) ?: first)) { prefs.edit { putString(key, write(it)) } }.apply { ways[key] = Way({ write(now) }) { keep(read(it)) } }

    private fun stack(key: String) = text(key, { all ->
        all.split(' ').mapNotNull { it.split(':').mapNotNull(String::toIntOrNull).takeIf { it.size == 2 } }.associate { it[0] to it[1] }
    }) { it.entries.joinToString(" ") { (id, tall) -> "$id:$tall" } }

    private fun flag(key: String, first: Boolean = true) = Kept(prefs.getBoolean(key, first)) { prefs.edit { putBoolean(key, it) } }
        .by(key) { said -> when (said.lowercase()) { "true", "on" -> true; "false", "off" -> false; else -> null } }

    private fun <T : Enum<T>> pick(key: String, all: List<T>) =
        Kept(prefs.getString(key, null).let { was -> all.find { it.name == was } } ?: all[0]) { prefs.edit { putString(key, it.name) } }
            .by(key) { said -> all.find { it.name.equals(said, true) } }

    private fun <T> Kept<T>.by(key: String, read: (String) -> T?) = apply {
        ways[key] = Way({ "${(now as? Enum<*>)?.name ?: now}" }) { said -> read(said)?.let(::keep) }
    }

    private class Kept<T>(first: T, private val write: (T) -> Unit) : ReadWriteProperty<Any?, T> {
        // Two maps in a different order are equal, but not the same.
        var now by mutableStateOf(first, referentialEqualityPolicy())
            private set
        override fun getValue(thisRef: Any?, property: KProperty<*>) = now
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) = keep(value)
        fun keep(value: T) {
            now = value
            write(value)
        }
    }
}
