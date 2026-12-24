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

/** What there is only one of, whether the home screen is there or another app is asking. */
class Cautley : Application() {
    val choices by lazy { Choices(this) }
    val pictures by lazy { Pictures(this) }
    val looks by lazy { Looks(this) }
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

/** Every [Look] that has been saved, and the way back to it. They are too big for Android's backup. */
class Looks(private val app: Cautley) {
    private val place = File(app.noBackupFilesDir, "looks")
    private val prefs = app.getSharedPreferences("home", Context.MODE_PRIVATE)
    private val turn = Mutex()

    var all by mutableStateOf(
        place.listFiles().orEmpty().filter { File(it, NAME).exists() }.sortedBy { it.name.toLongOrNull() ?: 0 }.map { Look(it, File(it, NAME).readText()) },
    )
        private set

    /** Keeps the home screen as it is now, which looks like [image]. */
    suspend fun save(image: Bitmap) = turn.withLock { withContext(Dispatchers.IO) {
        val folder = File(place, "${System.currentTimeMillis()}").apply { mkdirs() }
        val name = generateSequence(all.size + 1) { it + 1 }.map { "Look $it" }.first { new -> all.none { it.name == new } }
        val done = runCatching {
            app.pictures.save(folder)
            File(folder, "image").outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            File(folder, CHOICES).writeText(PARTS.joinToString("\u0000") { "$it=${app.choices[it]}" } + "\u0000$DOCK=${prefs.getString(DOCK, "")}")
            // Without a name it was never finished.
            File(folder, NAME).writeText(name)
        }.isSuccess
        if (!done) return@withContext false.also { folder.deleteRecursively() }
        all += Look(folder, name)
        publish()
        true
    } }

    suspend fun wear(look: Look) = turn.withLock {
        app.pictures.wear(look.folder)
        val said = withContext(Dispatchers.IO) { File(look.folder, CHOICES).readText().split('\u0000').map { it.substringBefore('=') to it.substringAfter('=') } }
        withContext(Dispatchers.Main) {
            for ((key, value) in said) if (key == DOCK) prefs.edit { putString(DOCK, value.ifEmpty { null }) } else app.choices[key] = value
            settled()
        }
    }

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
        /** Which app is where in the dock. */
        private const val DOCK = "top"
        /** What other apps may change one by one, and what a look is made of besides the wallpaper and the dock. */
        private val OPEN = listOf("face", "type", "fill", "tint", "hue", "behind", "seconds", "day", "events", "alarm", "counts", "shade")
        private val PARTS = OPEN + listOf("homeIcons", "listIcons", "favourites")
    }
}
