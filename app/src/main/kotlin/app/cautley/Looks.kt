package app.cautley

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.view.WindowManager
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
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** What there is only one of, whether the home screen is there or another app is asking. */
class Cautley : Application() {
    val choices by lazy { Choices(this) }
    val pictures by lazy { Pictures(this) }
    val looks by lazy { Looks(this) }
    val copies by lazy { Copies(this) }
    /** Outlives a home screen that Android rebuilds halfway through. */
    val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** While the home screen is in view: has it look again at what is in the dock. */
    var seen: (() -> Unit)? = null
}

val Context.cautley get() = applicationContext as Cautley

/** A home screen to come back to. All of it is in [folder]. */
class Look(val folder: File, name: String) {
    var name by mutableStateOf(name)
    val id: String get() = folder.name
    val image get() = File(folder, "image")
}

/** What a backup says about the widgets, what the home screen looked like, and when. */
class Unpacked(val widgets: String, val image: ByteArray?, val time: Long)

/** Every [Look] that has been saved, and the way back to it. They are too big for Android's backup. */
class Looks(private val app: Cautley) {
    private val place = File(app.noBackupFilesDir, "looks")
    private val prefs = app.getSharedPreferences("home", Context.MODE_PRIVATE)
    private val turn = Mutex()

    var all by mutableStateOf(kept())
        private set
    private fun kept() = place.listFiles().orEmpty().filter { File(it, NAME).exists() }.sortedBy { it.name.toLongOrNull() ?: 0 }.map { Look(it, File(it, NAME).readText()) }

    /** Keeps the home screen as it is now, which looks like [image]. */
    suspend fun save(image: Bitmap) = turn.withLock { withContext(Dispatchers.IO) {
        val folder = File(place, "${System.currentTimeMillis()}").apply { mkdirs() }
        val name = generateSequence(all.size + 1) { it + 1 }.map { "Look $it" }.first { new -> all.none { it.name == new } }
        val done = runCatching {
            app.pictures.save(folder)
            File(folder, "image").outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            write(folder, PARTS)
            // Without a name it was never finished.
            File(folder, NAME).writeText(name)
        }.isSuccess
        if (!done) return@withContext false.also { folder.deleteRecursively() }
        all += Look(folder, name)
        publish()
        true
    } }

    suspend fun wear(look: Look) = turn.withLock { read(look.folder, PARTS) }

    private fun write(folder: File, keys: Collection<String>) =
        File(folder, CHOICES).writeText(keys.joinToString("\u0000") { "$it=${app.choices[it]}" } + "\u0000$DOCK=${prefs.getString(DOCK, "")}")

    private suspend fun read(folder: File, keys: Collection<String>) {
        app.pictures.wear(folder)
        val said = withContext(Dispatchers.IO) { File(folder, CHOICES).readText().split('\u0000').map { it.substringBefore('=') to it.substringAfter('=') } }
        withContext(Dispatchers.Main) {
            for ((key, value) in said) if (key == DOCK) prefs.edit { putString(DOCK, value.ifEmpty { null }) } else if (key in keys) app.choices[key] = value
            settled()
        }
    }

    /** Writes everything that was chosen to [out], with every look, what there is to know about the [widgets] and an [image] of it all. Gives the time that is in it. */
    suspend fun pack(out: OutputStream, widgets: String, image: ByteArray? = null): Long = turn.withLock { withContext(Dispatchers.IO) {
        val home = File(app.cacheDir, HOME).apply { deleteRecursively() }.apply { mkdirs() }
        try {
            app.pictures.save(home)
            write(home, app.choices.keys - OWN)
            File(home, WIDGETS).writeText(widgets)
            if (image != null) File(home, IMAGE).writeBytes(image)
            // A zip only knows every other second.
            val now = System.currentTimeMillis() / 2000 * 2000
            ZipOutputStream(out.buffered()).use { zip ->
                for ((at, folder) in all.map { "$LOOKS/${it.id}" to it.folder } + (HOME to home)) for (file in folder.listFiles().orEmpty()) {
                    zip.putNextEntry(ZipEntry("$at/${file.name}").apply { time = now })
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            now
        } finally { home.deleteRecursively() }
    } }

    /** The way back. Looks that are not in there stay. Fails before anything has changed. */
    suspend fun unpack(from: InputStream): Unpacked = turn.withLock { withContext(Dispatchers.IO) {
        // Where the looks are, so that they only have to be moved.
        val folder = File(app.noBackupFilesDir, "unpacked").apply { deleteRecursively() }
        var time = 0L
        try {
            ZipInputStream(from.buffered()).use { zip ->
                for (entry in generateSequence { zip.nextEntry }) {
                    // Whoever made it, nothing of it may land anywhere else.
                    if (!INSIDE.matches(entry.name)) continue
                    time = entry.time
                    File(folder, entry.name).apply { parentFile!!.mkdirs() }.outputStream().use { zip.copyTo(it) }
                }
            }
            val home = File(folder, HOME)
            check(File(home, CHOICES).exists())
            place.mkdirs()
            for (look in File(folder, LOOKS).listFiles().orEmpty()) File(place, look.name).let {
                it.deleteRecursively()
                look.renameTo(it)
            }
            all = kept()
            publish()
            read(home, app.choices.keys - OWN)
            Unpacked(File(home, WIDGETS).takeIf(File::exists)?.readText().orEmpty(), File(home, IMAGE).takeIf(File::exists)?.readBytes(), time)
        } finally { folder.deleteRecursively() }
    } }

    /** Keeps the name it has been given. */
    fun name(look: Look) {
        val name = look.name.trim()
        app.work.launch { if (look.folder.exists()) File(look.folder, NAME).writeText(name) }
        publish()
    }

    fun remove(look: Look) {
        all -= look
        publish()
        app.work.launch { turn.withLock { look.folder.deleteRecursively() } }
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
        orders["look"]?.let { said -> all.find { it.id == said || it.name.equals(said, true) } }?.let { wear(it) }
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
        val screen = app.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        val done = pictures.choose(wall, dark, minOf(screen.width(), screen.height()), maxOf(screen.width(), screen.height()))
        if (done && wall.kind == Style.Subjects) withContext(Dispatchers.Main) { app.choices.behind = true }
    }

    private fun settled() {
        app.choices.shade.fall(app)
        app.seen?.invoke()
    }

    companion object {
        const val CHANGE = "app.cautley.CHANGE"
        const val MOST = 8
        private const val NAME = "name"
        private const val CHOICES = "choices"
        private const val WIDGETS = "widgets"
        private const val IMAGE = "image"
        private const val HOME = "home"
        private const val LOOKS = "looks"
        private val INSIDE = Regex("($HOME|$LOOKS/\\d{1,18})/[a-z]+(\\.[a-z]+)?")
        /** What means nothing on another phone. */
        private val OWN = setOf("guided", "widgets")
        /** Which app is where in the dock. */
        private const val DOCK = "top"
        /** What other apps may change one by one, and what a look is made of besides the wallpaper and the dock. */
        private val OPEN = listOf("face", "type", "fill", "tint", "hue", "behind", "seconds", "day", "events", "alarm", "counts", "shade")
        private val PARTS = OPEN + listOf("homeIcons", "listIcons", "favourites")
    }
}
