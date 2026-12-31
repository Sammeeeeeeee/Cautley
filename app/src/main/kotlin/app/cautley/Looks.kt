package app.cautley

import android.app.Application
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** What there is only one of, whether the home screen is there or another app is asking. */
class Cautley : Application() {
    val choices by lazy { Choices(this) }
    val pictures by lazy { Pictures(this) }
    val looks by lazy { Looks(this) }
    val forecast by lazy { Forecast(this, choices) }
    val hunch by lazy { Wits(this, R.raw.hunch, "hunch") }
    val errands by lazy { Errands(this) }
    /** Outlives a home screen that Android rebuilds halfway through. */
    val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** While the home screen is in view: has it look again at what is in the dock. */
    var seen: (() -> Unit)? = null
}

val Context.cautley get() = applicationContext as Cautley

/** Everything that was chosen, to come back to. All of it is in [folder]. */
class Look(val folder: File, name: String) {
    var name by mutableStateOf(name)
    val id: String get() = folder.name
    /** What it looks like, or else the wallpaper. */
    val image get() = listOf(IMAGE, "day.jpg", "night.jpg").map { File(folder, it) }.firstOrNull(File::exists)
    /** One a line: what it is, how tall, and its number on the phone it was saved on. Before 0.7 a look had nothing to say about them. */
    val widgets by lazy { File(folder, WIDGETS).takeIf(File::exists)?.readText() }

    companion object {
        const val IMAGE = "image"
        const val WIDGETS = "widgets"
    }
}

/** Every [Look] that has been saved, and the way back to it. */
class Looks(private val app: Cautley) {
    private val place = File(app.filesDir, "looks").also { place ->
        // Until 0.7 they were where Android copies nothing from.
        val old = File(app.noBackupFilesDir, "looks")
        for (look in old.listFiles().orEmpty()) look.renameTo(File(place.apply { mkdirs() }, look.name))
        old.delete()
        // What is left of an update that was cut short.
        for (left in place.listFiles().orEmpty()) {
            if (left.name.endsWith(OLD)) left.renameTo(File(place, left.name.removeSuffix(OLD)))
            if (left.name.endsWith(OLD) || left.name.endsWith(NEW)) left.deleteRecursively()
        }
    }
    private val prefs = app.getSharedPreferences("home", Context.MODE_PRIVATE)
    private val turn = Mutex()

    /** Those that may still come back. */
    private val gone: MutableSet<String> = ConcurrentHashMap.newKeySet()
    var all by mutableStateOf(kept())
        private set
    private fun kept() = place.listFiles().orEmpty().filter { it.name.toLongOrNull() != null && it.name !in gone && File(it, NAME).exists() }.sortedBy { it.name.toLong() }.map { Look(it, File(it, NAME).readText()) }

    /** Only the main thread changes them: a page that is being laid out as another does so may never show it. */
    private suspend fun become(now: () -> List<Look>) = withContext(Dispatchers.Main) { all = now() }

    private fun fresh() = generateSequence(all.size + 1) { it + 1 }.map { "Look $it" }.first { new -> all.none { it.name == new } }

    /** The one that was put on last, by its number. It may have been changed since. */
    private var last by mutableStateOf(prefs.getString(LAST, null))
    val worn get() = all.find { it.id == last }
    private fun wears(id: String?) {
        last = id
        prefs.edit { putString(LAST, id) }
    }

    /** Keeps everything as it is now, which looks like [image]. If nobody is there to ask or to see it, it is only kept [forNow]. */
    suspend fun save(image: Bitmap?, forNow: Boolean = false) = turn.withLock { withContext(Dispatchers.IO) {
        val folder = generateSequence(System.currentTimeMillis()) { it + 1 }.map { File(place, "$it") }.first { !it.exists() }
        val name = if (forNow) BEFORE else fresh()
        if (!write(folder, image, name, forNow)) return@withContext false
        become { all + Look(folder, name) }
        if (!forNow) wears(folder.name)
        publish()
        true
    } }

    /** Makes a [look] what is here now. Its number stays, so whatever asks for it gets that from now on. */
    suspend fun update(look: Look, image: Bitmap?) = turn.withLock { withContext(Dispatchers.IO) {
        val new = File(place, look.id + NEW).apply { deleteRecursively() }
        if (!write(new, image, look.name.trim())) return@withContext false
        if (!look.folder.exists() || !swap(look.folder, new)) {
            new.deleteRecursively()
            return@withContext false
        }
        become { all.map { if (it.id == look.id) Look(it.folder, it.name) else it } }
        wears(look.id)
        true
    } }

    /** Puts a [new] look in the place of the one in this [folder], if there is one, or leaves that as it was. */
    private fun swap(folder: File, new: File): Boolean {
        val old = File(place, folder.name + OLD).apply { deleteRecursively() }
        if (folder.exists() && !folder.renameTo(old)) return false
        if (!new.renameTo(folder)) return false.also { old.renameTo(folder) }
        old.deleteRecursively()
        return true
    }

    private suspend fun write(folder: File, image: Bitmap?, name: String, forNow: Boolean = false) = runCatching {
        folder.mkdirs()
        app.pictures.save(folder)
        if (image != null) File(folder, Look.IMAGE).renew { image.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        if (forNow) File(folder, FOR_NOW).createNewFile()
        File(folder, HERE).createNewFile()
        File(folder, CHOICES).writeText((app.choices.keys - OWN).joinToString("\u0000") { "$it=${app.choices[it]}" } + "\u0000$DOCK=${prefs.getString(DOCK, "")}")
        File(folder, Look.WIDGETS).writeText(widgets().joinToString("\n"))
        // Without a name it was never finished.
        File(folder, NAME).writeText(name)
    }.onFailure { folder.deleteRecursively() }.isSuccess

    private fun widgets() = AppWidgetManager.getInstance(app).let { manager ->
        app.choices.widgets.entries.mapNotNull { (id, tall) -> manager.getAppWidgetInfo(id)?.let { "${it.provider.flattenToString()} $tall $id" } }
    }
    /** One from 0.6 knows nothing of the first two. */
    private fun said(look: Look) = mapOf("hides" to "0.5", "blur" to "0") + File(look.folder, CHOICES).readText().split('\u0000').associate { it.substringBefore('=') to it.substringAfter('=') }

    /** Whether a look has all that [next] would replace. Apps that came to the dock by themselves are no loss. */
    suspend fun saved(next: Look) = turn.withLock { withContext(Dispatchers.IO) {
        fun own(dock: String?) = dock.orEmpty().lines().filter { it in app.choices.favourites }
        fun kinds(widgets: List<String>) = widgets.filter(String::isNotEmpty).map { it.substringBeforeLast(' ') }
        val changes = said(next).keys.filter { it in app.choices.keys && it !in OWN && it !in STAYS }
        all.any { look -> runCatching {
            val said = FIRST + said(look)
            changes.all { said[it] == app.choices[it] } && own(said[DOCK]) == own(prefs.getString(DOCK, null)) &&
                (next.widgets == null || look.widgets?.lines()?.let(::kinds) == kinds(widgets())) && app.pictures.hangs(look.folder)
        }.getOrDefault(false) }
    } }

    /** Puts on a [look], or fails before anything has changed. Widgets that are not on this phone yet are left out: only the home screen can ask for them. */
    suspend fun wear(look: Look) = turn.withLock {
        val here = File(look.folder, HERE)
        // All of it is read before any of it is put on.
        val (said, known, widgets) = withContext(Dispatchers.IO) { Triple(said(look), here.exists(), look.widgets) }
        app.pictures.wear(look.folder)
        withContext(Dispatchers.Main) {
            app.choices.settle(false)
            for ((key, value) in said) when (key) {
                DOCK -> prefs.edit { putString(DOCK, value.ifEmpty { null }) }
                // Only from another phone. Here an older look must neither give away what has been hidden since, nor hide again what no longer is.
                "hidden" -> if (!known) app.choices.hidden += value.lines().filter(String::isNotEmpty)
                "blinds" -> if (!known && value == "true") app.choices.blinds = true
                "suggests" -> app.choices.suggest(value == "true")
                !in OWN -> app.choices[key] = value
            }
            widgets?.let(::dress)
            wears(look.id)
            settled()
        }
        withContext(Dispatchers.IO) { runCatching { here.createNewFile() } }
    }

    /** Puts up the widgets on this [list] that Android still has for us, by their number or else by what they are. */
    private fun dress(list: String) {
        val manager = AppWidgetManager.getInstance(app)
        val free = AppWidgetHost(app, Widgets.HOST).appWidgetIds.associateWith { manager.getAppWidgetInfo(it)?.provider?.flattenToString() }.toMutableMap()
        val wanted = list.lines().map { it.split(' ') }.filter { it.size == 3 }
        val same = wanted.map { (of, _, id) -> id.toIntOrNull()?.takeIf { free[it] == of }?.also(free::remove) }
        app.choices.widgets = wanted.zip(same).mapNotNull { (one, id) ->
            val here = id ?: free.entries.find { it.value == one[0] }?.key?.also(free::remove) ?: return@mapNotNull null
            here to (one[1].toIntOrNull() ?: return@mapNotNull null)
        }.toMap()
    }

    /** Whether a look has a widget of this kind, so that it had better stay. */
    fun needs(widget: ComponentName) = widget.flattenToString().let { of -> all.any { look -> look.widgets.orEmpty().lines().any { it.substringBefore(' ') == of } } }

    /** The packages of the apps hidden in it, and of those hidden here since. */
    private fun hidden(look: Look) = (said(look)["hidden"].orEmpty().lines() + app.choices.hidden).filter(String::isNotEmpty).map { it.substringBefore('/') }.toSet()
    /** Whether there is anything about hidden apps in it. */
    suspend fun hides(look: Look) = withContext(Dispatchers.IO) { runCatching {
        val hidden = hidden(look)
        (said(look).filterKeys { it == "hidden" || it in APPS }.values + look.widgets.orEmpty()).any { list -> list.lines().any { it.substringBefore('/') in hidden } }
    }.getOrDefault(true) }

    /** Writes one [look] to a file of its own. Unless it is the [whole] of it, hidden apps are left out. */
    suspend fun pack(look: Look, out: OutputStream, whole: Boolean) = turn.withLock { withContext(Dispatchers.IO) {
        val hidden = if (whole) emptySet() else hidden(look)
        fun seen(all: String) = all.lines().filter { it.substringBefore('/') !in hidden }.joinToString("\n")
        val dock = said(look)[DOCK].orEmpty()
        ZipOutputStream(out.buffered()).use { zip ->
            for (file in look.folder.listFiles()!!) {
                // Before 0.7 the picture had the next things in the calendar in it. It also shows the dock.
                if (file.name == FOR_NOW || file.name == HERE || file.name == Look.IMAGE && (look.widgets == null || seen(dock) != dock)) continue
                zip.putNextEntry(ZipEntry("$LOOKS/${look.id}/${file.name}"))
                when {
                    file.name == NAME -> zip.write(look.name.trim().toByteArray())
                    file.name == CHOICES && !whole ->
                        zip.write((said(look) - STAYS).map { (key, value) -> "$key=${if (key in APPS) seen(value) else value}" }.joinToString("\u0000").toByteArray())
                    file.name == Look.WIDGETS && !whole -> zip.write(seen(look.widgets!!).toByteArray())
                    else -> file.inputStream().use { it.copyTo(zip) }
                }
                zip.closeEntry()
            }
        }
    } }

    /** Adds the look in a file, or fails before anything has changed. A backup from 0.6 has several, and the home screen of then. */
    suspend fun unpack(from: InputStream) = turn.withLock { withContext(Dispatchers.IO) {
        // On the same disk as the looks, so that they only have to be moved.
        val folder = File(app.noBackupFilesDir, "unpacked").apply { deleteRecursively() }
        var time = 0L
        var left = MOST
        try {
            ZipInputStream(from.buffered()).use { zip ->
                for (entry in generateSequence { zip.nextEntry }) {
                    // Whoever made it, nothing of it may land anywhere else.
                    if (!INSIDE.matches(entry.name)) continue
                    time = entry.time
                    // Every file takes up some room, even one with nothing in it.
                    left -= LEAST
                    check(left > 0) { "Too much" }
                    val much = File(folder, entry.name).apply { parentFile!!.mkdirs() }.outputStream().use { zip.copyTo(it, if (entry.name.substringAfterLast('/') in WORDS) MOST_WORDS else left) }
                    left -= much
                }
            }
            val home = File(folder, HOME)
            val new = (File(folder, LOOKS).listFiles().orEmpty().toList() + home).filter { File(it, CHOICES).exists() }.associateBy { if (it == home) "$time" else it.name }
            check(new.isNotEmpty())
            place.mkdirs()
            gone -= new.keys
            if (last in new) wears(null)
            for ((id, look) in new) {
                if (!File(look, NAME).exists()) File(look, NAME).writeText(fresh())
                check(swap(File(place, id), look))
            }
            val kept = kept()
            become { kept.map { look -> all.find { it.id == look.id && it.id !in new } ?: look } }
            publish()
        } finally { folder.deleteRecursively() }
    } }

    /** Keeps the name it has been given. */
    fun name(look: Look) {
        // An update may be putting another folder in its place. Without room for it, it goes by its old name after a restart.
        app.work.launch { turn.withLock { if (look.folder.exists()) runCatching { File(look.folder, NAME).renew { it.write(look.name.trim().toByteArray()); true } } } }
        publish()
    }

    /** Takes a look away, and [then] whatever only it still needed. */
    fun remove(look: Look, then: () -> Unit = {}): Note {
        gone += look.id
        all -= look
        publish()
        return Note("Removed", {
            if (gone.remove(look.id)) {
                all = (all + look).sortedBy { it.id.toLongOrNull() ?: 0 }
                publish()
            }
        }) {
            if (last == look.id) wears(null)
            app.work.launch { turn.withLock { if (gone.remove(look.id)) look.folder.deleteRecursively() } }
            then()
        }
    }

    /** Tells Android, and through it whatever app runs routines. */
    fun publish() {
        app.work.launch { telling.withLock { runCatching {
            val android = app.getSystemService(ShortcutManager::class.java)
            // One is in the manifest.
            android.dynamicShortcuts = all.take(android.maxShortcutCountPerActivity - 1).mapIndexed { i, look ->
                ShortcutInfo.Builder(app, look.id).setShortLabel(look.name.ifBlank { "Look ${i + 1}" }).setRank(i)
                    .setIcon(Icon.createWithResource(app, R.mipmap.ic_launcher))
                    .setIntent(Intent(app, Act::class.java).setAction(CHANGE).putExtra("look", look.id)).build()
            }
        } } }
    }
    private val telling = Mutex()

    /**
     * Does what another app asks: "look" by name, "wallpaper" by name or the next one or any, or a choice by its key.
     * What makes no sense is left alone.
     */
    suspend fun obey(orders: Map<String, String>) {
        // Whoever is trying a wallpaper on has to make way too.
        withContext(Dispatchers.Main) { app.choices.settle(false) }
        orders["look"]?.let { said -> all.find { it.id == said || it.name.equals(said, true) } }?.let { look ->
            // Nobody is there to ask, so what would be lost is kept, in place of the last time. With another name it is there to stay.
            val last = all.filter { it.name == BEFORE && File(it.folder, FOR_NOW).exists() }
            if (saved(look)) wear(look) else if (save(null, forNow = true)) {
                wear(look)
                withContext(Dispatchers.Main) { last.forEach { remove(it).finish() } }
            }
        }
        orders["wallpaper"]?.let { hang(it) }
        withContext(Dispatchers.Main) {
            for ((key, value) in orders) if (key in OPEN) app.choices[key] = value
            if ("shade" in orders) settled()
        }
        // The home screen does this itself, once nobody is looking.
        if (app.seen == null) app.pictures.share(app.resources.configuration.dark)
    }

    private suspend fun hang(said: String) {
        val pictures = app.pictures
        // Whichever is up now makes way.
        val dark = pictures.nights && app.resources.configuration.dark
        val now = pictures.wall(dark)
        val wall = when (said.lowercase()) {
            "next" -> Wall.entries.filter { now == null || it.kind == now.kind }.let { it[(it.indexOf(now) + 1) % it.size] }
            "random" -> (Wall.entries - setOfNotNull(now)).random()
            else -> Wall.entries.find { it.name.equals(said, true) || it.says.equals(said, true) } ?: return
        }
        val (wide, tall) = app.screen()
        val done = pictures.choose(wall, dark, wide, tall)
        if (done && wall.kind == Style.Subjects) withContext(Dispatchers.Main) { app.choices.behind = true }
    }

    private fun settled() {
        app.choices.shade.fall(app)
        app.seen?.invoke()
    }

    companion object {
        const val CHANGE = "app.cautley.CHANGE"
        private const val NAME = "name"
        private const val CHOICES = "choices"
        private const val BEFORE = "Before"
        private const val FOR_NOW = "fornow"
        /** Marks one whose hidden apps this phone knows of. */
        private const val HERE = "here"
        private const val LAST = "look"
        private const val OLD = ".old"
        private const val NEW = ".new"
        private const val HOME = "home"
        private const val LOOKS = "looks"
        private val INSIDE = Regex("($HOME|$LOOKS/\\d{1,18})/[a-z]+(\\.[a-z]+)?")
        /** How much there may be in a file with looks, and how much of it in one that is read as words. */
        private const val MOST = 500_000_000L
        private const val MOST_WORDS = 1_000_000L
        private const val LEAST = 4_096L
        private val WORDS = setOf(NAME, CHOICES, Look.WIDGETS, WALLS)
        /** What a look does not decide. Widgets have a list of their own. */
        private val OWN = setOf("guided", "asked", "widgets", "lost", "others", "hourly", "hour", "place", "world", "since", "errands", "smart")
        /** What one from before 0.9 leaves as it is. None of it was there yet. */
        private val FIRST = listOf("weather", "sun", "tilt", "suggests").associateWith { "false" } + ("kinds" to Element.entries.joinToString(" "))
        /** Which app is where in the dock. */
        private const val DOCK = "top"
        /** Which of it are lists of apps. */
        private val APPS = setOf("favourites", "elsewhere", "icons", DOCK)
        /** What a look only adds to, and only once. */
        private val STAYS = setOf("hidden", "blinds")
        /** What other apps may change one by one. */
        private val OPEN = listOf("face", "type", "fill", "tint", "hue", "behind", "hides", "blur", "seconds", "day", "events", "tasks", "alarm", "live", "counts", "shade")
    }
}
