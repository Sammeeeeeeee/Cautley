package app.cautley

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.app.WallpaperManager.FLAG_SYSTEM
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.net.Uri
import android.os.Environment
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas as Drawing
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.edit
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.scale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A wallpaper, a blurred copy for behind lists, and what to colour the launcher with.
 * Android shows the phone's own wallpaper to everyone but lets few read it. Unread, it has no copies, and shows through instead.
 */
class Picture(
    val sharp: ImageBitmap?, val soft: ImageBitmap?, val accent: Color,
    /** Its next strongest colour. */
    val second: Color,
    val dark: Boolean, val veil: Float = 0f,
    /** Whether it is dark high up, where the status bar is and the smallest clock, and how much more veil that one needs. */
    val high: Boolean = dark, val haze: Float = 0f,
    /** How much dark it takes for light words to be clear on it. */
    val shade: Float = .72f,
) {
    /** How near everything in it is, once somebody wants to know, or that nobody can say. */
    var near by mutableStateOf<Bitmap?>(null)
    var lost by mutableStateOf<String?>(null)
    var front by mutableStateOf<Front?>(null)
        private set
    private var last by mutableStateOf<Front?>(null)
    private val come = Animatable(1f)
    val bent by lazy { Bent() }

    /** How near the clock is, from 0 to 1. With nothing in front of it, or as long as that is not [out], it is nearer than anything. */
    fun stands(out: Float) = lerp(1f, fronts().fold(0f) { all, (front, much) -> max(all, front.than * much) }.let { if (it == 0f) 1f else it / 255 }, out)

    /** Puts something else in front of the clock. */
    suspend fun show(next: Front) {
        if (next === front) return
        last = front
        come.snapTo(0f)
        front = next
        try { if (last != null) come.animateTo(1f, tween(220)) } finally { last = null }
    }

    /** What is in front, and how much of it. Of two of them one is always part of the other, so that one is all there while the rest comes or goes. */
    fun fronts(): List<Pair<Front, Float>> {
        val now = front ?: return emptyList()
        val old = last?.takeIf { it.than != now.than } ?: return listOf(now to 1f)
        return if (old.than > now.than) listOf(now to come.value, old to 1f) else listOf(old to 1 - come.value, now to 1f)
    }

    /** The same for what is blurred. */
    fun fars() = listOf(last to 1 - come.value, front to if (last == null) 1f else come.value).mapNotNull { (front, much) -> front?.far?.let { it to much } }
}

/** What of a photo is in front of the clock, as how much of each pixel is: all that is nearer [than] this. The rest is there as [far], if it is to [blur]. */
class Front(val than: Int, val shape: Bitmap, val blur: Int, val far: ImageBitmap?)

private val NAMES = listOf("day", "late", "night")

/** A wallpaper that hung here before: one of ours, or the photo in this [file]. */
class Past(val file: File) {
    val id = file.name.substringBefore('.').toLong()
    val wall = Wall.entries.find { it.name == file.extension }
    private val words = File(file.path + SAYS)
    /** What it is, if that is known. */
    val says = wall?.run { "$says, $by" } ?: words.takeIf(File::exists)?.readText()

    fun name(says: String) = words.writeText(says)
    fun delete() {
        file.delete()
        words.delete()
    }

    companion object {
        const val SAYS = ".says"
        /** So many are kept, and so many of Muzei's: it may bring a new one every hour. */
        const val MOST = 20
        const val WORKS = 10
    }
}

/** What is to take the place of each of these wallpapers, or null where there is to be none. Their [files] lie next to where they belong. */
private class Trial(
    val photos: Map<String, Picture?>, val files: Map<String, File> = emptyMap(),
    val wall: Wall? = null, val says: String? = null, val from: Past? = null,
) {
    fun near(name: String) = File(files.getValue(name).path.removeSuffix("new") + "near")
    fun delete() = files.forEach { (name, file) ->
        near(name).delete()
        file.delete()
    }
}

/** The file in a look that says which of ours its wallpapers are. */
const val WALLS = "walls"
private const val MUZEI = "Muzei"
private const val SAID = "Says"
private val TRIED = Regex("(day|late|night)\\.\\d+\\.(new|near)")

/** The phone's wallpaper, or a picture chosen here for the day, and if wanted another for dark mode. */
class Pictures(private val context: Context) {
    private val prefs = context.getSharedPreferences("home", Context.MODE_PRIVATE)
    private val manager = context.getSystemService(WallpaperManager::class.java)
    var day by mutableStateOf<Picture?>(null)
        private set
    var night by mutableStateOf<Picture?>(null)
        private set
    /** What the one for the day turns into in dark mode, if it does. */
    private var late by mutableStateOf<Picture?>(null)
    private var phone by mutableStateOf<Picture?>(null)
    private var seen: Any? = null
    private val turn = Mutex()
    /** What hangs on trial. It is not kept unless somebody says so. */
    private var trial by mutableStateOf<Trial?>(null)
    private var trials = 0

    /** Those that hung here before, the last one first. */
    var past by mutableStateOf(emptyList<Past>())
        private set
    private val shelf = File(context.filesDir, "earlier")

    /** When this phone got the launcher. A copy that goes to another phone finds another time there. */
    private val since = context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime
    init {
        // The numbers of another phone's wallpapers mean nothing here.
        if (prefs.getLong("sharedOn", 0) != since) prefs.edit { remove("shared").remove("sharedId") }
    }

    /** Whether the colours of the wallpaper are known. Until then there is nothing worth showing. */
    var ready by mutableStateOf(false)
        private set

    /** Whether the phone's wallpaper may be read, so that the glass can bend it. */
    var readable by mutableStateOf(true)
        private set

    /** Whether the phone's wallpaper is Muzei's. */
    var muzei by mutableStateOf(false)
        private set

    /** Whether that is what is to be seen here. */
    fun muzei(dark: Boolean) = muzei && of(dark) === phone

    fun of(dark: Boolean) = (if (dark) at("night") ?: at("late") ?: at("day") else at("day")) ?: phone
    private fun at(name: String): Picture? {
        val trial = trial
        return if (trial != null && name in trial.photos) trial.photos[name] else if (name == "day") day else if (name == "night") night else late
    }
    private fun trial(dark: Boolean) = trial?.takeIf { place(dark) in it.photos }
    private fun place(dark: Boolean) = if (dark) "night" else "day"
    private fun file(name: String) = File(context.filesDir, "$name.jpg")
    private fun kept(name: String) = File(context.filesDir, "$name.near")

    suspend fun load(darkFirst: Boolean) = turn.withLock { withContext(Dispatchers.Default) {
        trial = null
        context.filesDir.listFiles { it.name.matches(TRIED) }?.forEach(File::delete)
        past = shelved()
        for (name in if (darkFirst) listOf("night", "late", "day") else listOf("day", "night", "late")) {
            // Without one there is still the phone's own. Without a home screen there is nothing.
            set(name, runCatching { saved(name) }.getOrNull())
            if (of(darkFirst) != null) ready = true
        }
    } }

    /** The phone's wallpaper as it is now. One chosen in Android after ours takes its place. */
    suspend fun look(dark: Boolean) = turn.withLock { withContext(Dispatchers.Default) {
        val ours = prefs.getInt("sharedId", 0)
        val id = manager.getWallpaperId(FLAG_SYSTEM)
        // Unless ours was only just reaching the phone.
        if (ours != 0 && ours != id && ours == prefs.getInt("sharedId", 0)) {
            prefs.edit { remove("sharedId") }
            take(true)
            take(false)
        }
        readable = Environment.isExternalStorageManager()
        val colours = manager.getWallpaperColors(FLAG_SYSTEM)
        val live = manager.wallpaperInfo
        muzei = live?.packageName == Muzei.APP
        val work = if (muzei) Muzei.work(context) else null
        val now = listOf(id, readable, dark, colours, work?.id)
        if (now == seen) return@withContext
        val photo = when {
            muzei -> context.resources.displayMetrics.run { Muzei.picture(context, widthPixels, heightPixels) }
            readable && live == null -> runCatching { manager.drawable?.toBitmap() }.getOrNull()
            else -> null
        }
        // Muzei may still have been fetching its own.
        seen = if (muzei && photo == null) emptyList() else now
        // Muzei shows another by itself, so each is kept as it comes.
        if (work != null && photo != null && prefs.getLong("work", -1) != work.id) {
            shelve(null, work.says) { it.renew(written(photo)) }
            prefs.edit { putLong("work", work.id) }
        }
        // Android would hold on to all of it for as long as we run.
        manager.forgetLoadedWallpaper()
        phone = if (photo != null) picture(photo.fitted(), dark) else colours?.let {
            val main = listOfNotNull(it.primaryColor, it.secondaryColor, it.tertiaryColor).map { Color(it.toArgb()) }
            val (ink, veil) = stand(main, dark)
            Picture(null, null, accent(it), second(accent(it), main, ink), ink, veil)
        }
        ready = true
    } }

    /** No bigger than the screen. */
    private fun Bitmap.fitted(): Bitmap {
        val soft = readable()
        val by = context.resources.displayMetrics.run { max(widthPixels / width.toFloat(), heightPixels / height.toFloat()) }
        return if (by < .9f) soft.scale((width * by).roundToInt(), (height * by).roundToInt()) else soft
    }

    /** Hangs the middle of the photo at [uri], at the size of the screen. Unless it is to be [kept], only on trial. */
    suspend fun choose(uri: Uri, dark: Boolean, width: Int, height: Int, kept: Boolean = true) = hang(kept) {
        ready(dark, mapOf(place(dark) to written(middle(ImageDecoder.createSource(context.contentResolver, uri), width, height))))
    }

    /** Hangs one of ours. If it is drawn, it comes with a dark one. */
    suspend fun choose(wall: Wall, dark: Boolean, width: Int, height: Int, kept: Boolean = true) = hang(kept) { ours(wall, dark, width, height) }

    /** Hangs one that hung here before. */
    suspend fun choose(past: Past, dark: Boolean, width: Int, height: Int, kept: Boolean = true) = hang(kept) {
        if (past.wall != null) ours(past.wall, dark, width, height, past)
        else ready(dark, mapOf(place(dark) to copied(past.file)), says = past.says, from = past)
    }

    private fun CoroutineScope.ours(wall: Wall, dark: Boolean, width: Int, height: Int, from: Past? = null): Trial {
        val names = if (dark) listOf("night") else if (wall.photo == 0) listOf("day", "late") else listOf("day")
        return ready(dark, names.associateWith { written(wall.paint(context, it != "day", width, height)) }, wall, from = from)
    }

    private fun copied(from: File) = { to: OutputStream -> from.inputStream().use { it.copyTo(to) }; true }
    private fun written(photo: Bitmap) = { to: OutputStream -> photo.compress(Bitmap.CompressFormat.JPEG, 95, to) }

    /** Writes down what is to hang, or fails and leaves nothing behind. Opens what was written: a few pixels can decide on its colours, and those have to be the same after a restart. */
    private fun CoroutineScope.ready(dark: Boolean, photos: Map<String, (OutputStream) -> Boolean>, wall: Wall? = null, says: String? = null, from: Past? = null): Trial {
        // By now somebody may have moved on to the next.
        ensureActive()
        val mark = trials++
        val files = mutableMapOf<String, File>()
        return runCatching {
            for ((name, write) in photos) files[name] = File(context.filesDir, "$name.$mark").fresh(write)
            val none = if (dark) emptyMap() else mapOf<String, Picture?>("late" to null)
            Trial(none + files.mapValues { (name, file) -> checkNotNull(saved(name, file)) }, files, wall, says, from)
        }.onFailure { files.values.forEach(File::delete) }.getOrThrow()
    }

    /** Makes something [ready] and hangs it, or changes nothing. */
    private suspend fun hang(kept: Boolean, ready: CoroutineScope.() -> Trial) = turn.withLock { withContext(Dispatchers.IO) {
        runCatching {
            val new = ready()
            val old = trial
            if (kept) runCatching { keep(new) }.onFailure { new.delete() }.getOrThrow() else trial = new
            old?.delete()
        }.isSuccess
    } }

    /** Keeps what hangs on trial, if anything does. */
    suspend fun keep() = turn.withLock { withContext(Dispatchers.IO) { runCatching { trial?.let(::keep) }.isSuccess } }

    /** Puts back what hung before the trial. */
    suspend fun drop() = turn.withLock { withContext(Dispatchers.IO) {
        val old = trial
        trial = null
        old?.delete()
    } }

    /** Whether this one from before hangs on trial. */
    fun tries(past: Past) = trial?.from?.id == past.id

    private fun keep(new: Trial) {
        // It is not the wallpaper chosen in Android that takes the place of ours now.
        if ("day" in new.photos && new.photos["day"] == null) prefs.edit { remove("sharedId") }
        for (dark in listOf(false, true)) if (place(dark) in new.photos) shelve(dark) { from, to -> to.renew(copied(from)) }
        for ((name, file) in new.files) {
            file(name).become(file)
            near(name, new)
        }
        for (dark in listOf(false, true)) if (place(dark) in new.photos) came(dark, new.wall, new.says)
        for ((name, photo) in new.photos) if (photo == null) forget(name) else set(name, photo)
        trial = null
        tidy(new.photos.keys)
    }

    /** What hangs in one of these places is not from before. */
    private fun tidy(names: Collection<String>) {
        for (dark in listOf(false, true)) file(place(dark)).takeIf { place(dark) in names && it.exists() }?.let { photo ->
            shelved().filter { it.same(if (dark) nightly else daily, photo) }.forEach(Past::delete)
        }
        past = shelved()
    }

    /** Keeps what has been found out about a photo together with it. */
    private fun near(name: String, of: Trial) {
        val known = of.near(name).renameTo(kept(name))
        prefs.edit { putString(kept(name).name, if (known) "${file(name).lastModified()}" else null) }
    }

    private fun Past.same(wall: Wall?, photo: File) = this.wall == wall && (wall != null || file.length() == photo.length() && file.readBytes().contentEquals(photo.readBytes()))

    private fun shelved() = shelf.listFiles().orEmpty().filter { it.extension == "jpg" || Wall.entries.any { wall -> wall.name == it.extension } }.map(::Past).sortedByDescending(Past::id)

    /** Keeps what hangs for another time. The phone's own goes along if it may be read. */
    private fun shelve(dark: Boolean, put: (File, File) -> Unit) {
        val from = file(place(dark))
        if (from.exists()) shelve(if (dark) nightly else daily, prefs.getString(place(dark) + SAID, null)) { put(from, it) }
        else if (!dark && !muzei) phone?.sharp?.let { own -> shelve(null, null) { it.renew(written(own.asAndroidBitmap())) } }
    }

    /** Keeps this [wall] or what is [put] down, which [says] what it is. Nothing is there twice, and the oldest make way. */
    private fun shelve(wall: Wall?, says: String?, put: (File) -> Unit) {
        runCatching {
            shelf.mkdirs()
            val all = shelved()
            val to = File(shelf, "${max(System.currentTimeMillis(), (all.firstOrNull()?.id ?: 0) + 1)}.${wall?.name ?: "jpg"}")
            if (wall != null) to.createNewFile() else put(to)
            if (says != null) Past(to).name(says)
            for (it in all) if (it.same(wall, to)) it.delete()
            val (works, others) = shelved().partition { it.wall == null && it.says != null }
            (works.drop(Past.WORKS) + others.drop(Past.MOST)).forEach(Past::delete)
        }
        past = shelved()
    }

    private fun saved(name: String, from: File = file(name)) = from.takeIf(File::exists)?.let { opened(it) }?.let { picture(it, name != "day") }

    private fun set(name: String, picture: Picture?) = when (name) {
        "day" -> day = picture
        "night" -> night = picture
        else -> late = picture
    }

    private fun forget(name: String) {
        file(name).delete()
        set(name, null)
    }

    /** Which of ours it is, if it is one. */
    fun wall(dark: Boolean): Wall? = (trial(dark) ?: return if (dark) nightly else daily).wall
    private var daily by mutableStateOf(named("dayWall"))
    private var nightly by mutableStateOf(named("nightWall"))
    private fun named(key: String) = prefs.getString(key, null).let { was -> Wall.entries.find { it.name == was } }
    private fun came(dark: Boolean, wall: Wall?, says: String? = null) {
        if (dark) nightly = wall else daily = wall
        prefs.edit {
            putString(place(dark) + "Wall", wall?.name)
            putString(place(dark) + SAID, says)
        }
    }

    /** Finds out how near everything in the wallpaper is. Unless it [may] take all that work, only if that is known already. If there was no memory for it, it only tries [again] when told to. */
    suspend fun seek(dark: Boolean, may: Boolean, again: Boolean) = withContext(Dispatchers.Default) {
        val picture = of(dark) ?: return@withContext
        val sharp = picture.sharp ?: return@withContext
        // There may be more memory by the time somebody asks again.
        if (picture.near != null || picture.lost != null && !(again && picture.lost == Depth.NO_ROOM)) return@withContext
        val (kept, name, trial) = turn.withLock {
            val trial = trial?.takeIf { here -> here.photos.values.any { it === picture } }
            val name = trial?.photos?.entries?.find { it.value === picture }?.key
                ?: if (picture === phone) "phone" else if (picture === night) "night" else if (picture === late) "late" else if (picture === day) "day" else return@withContext
            // Of ours it is known.
            if (picture !== phone) (if (trial != null) trial.wall else if (name == "night") nightly else daily)?.let { wall ->
                picture.lost = runCatching { picture.near = wall.near(context, name != "day", sharp.width, sharp.height) }.exceptionOrNull()?.let(Depth::why)
                return@withContext
            }
            if (trial != null) return@withLock Triple(trial.near(name), name, trial)
            val of = if (picture === phone) "$seen" else "${file(name).lastModified()}"
            // What was found in the photo before this one is of no use.
            val kept = kept(name).also {
                if (prefs.getString(it.name, null) != of) {
                    it.delete()
                    prefs.edit { putString(it.name, of) }
                }
            }
            Triple(kept, name, null)
        }
        if (!may && !kept.exists()) return@withContext
        seeking.withLock {
            if (picture.near == null) picture.lost = runCatching { picture.near = finder.near(sharp.asAndroidBitmap(), kept) }.exceptionOrNull()?.let(Depth::why)
        }
        // Meanwhile the trial may have come to an end, one way or the other.
        if (trial != null && kept.exists()) turn.withLock { if (picture === if (name == "night") night else day) near(name, trial) else if (this@Pictures.trial !== trial) kept.delete() }
    }
    private val finder by lazy { Finder(context) }
    /** One at a time: each takes all cores, and a lot of memory. */
    private val seeking = Mutex()

    /** Puts a copy of the wallpaper in [folder], with all that is known about it. */
    suspend fun save(folder: File) = turn.withLock { withContext(Dispatchers.IO) {
        for (name in NAMES) {
            val from = file(name).takeIf(File::exists) ?: continue
            from.copyTo(File(folder, from.name), true)
            val kept = kept(name)
            if (kept.exists() && prefs.getString(kept.name, null) == "${from.lastModified()}") kept.copyTo(File(folder, kept.name), true)
        }
        // The phone's own, as long as we may read it. Later it may be another.
        if (day == null) phone?.sharp?.let { photo -> File(folder, file("day").name).renew { photo.asAndroidBitmap().compress(Bitmap.CompressFormat.JPEG, 95, it) } }
        File(folder, WALLS).writeText("${if (day == null && muzei) MUZEI else daily?.name}\n${nightly?.name}")
    } }

    /** Which wallpapers are not the same here as in [folder]. */
    private fun others(folder: File) = NAMES.filter { name ->
        val (here, there) = file(name) to File(folder, file(name).name)
        (name == "night" || File(folder, file("day").name).exists()) && !(there.length() == here.length() && (!there.exists() || there.readBytes().contentEquals(here.readBytes())))
    }

    /** Whether [folder] has what hangs now. The phone's own wallpaper cannot be compared, so it counts as the same. */
    fun hangs(folder: File) = others(folder).none { it != "day" || file(it).exists() }

    /**
     * Hangs what was saved in [folder], or fails before anything has changed. Where there was nothing of ours for the day, that stays as it is.
     * If it was Muzei's then, and the phone still has Muzei, there is something newer to see than what was saved.
     */
    suspend fun wear(folder: File) = turn.withLock { withContext(Dispatchers.IO) {
        fun of(name: String) = File(folder, file(name).name)
        val days = of("day").exists()
        val walls = runCatching { File(folder, WALLS).readLines() }.getOrDefault(emptyList())
        val turns = walls.firstOrNull() == MUZEI && Muzei.hangs(context)
        // A routine may ask for the same again and again. What hangs already is not hung again.
        val names = others(folder)
        val new = names.filter { of(it).exists() && !(turns && it != "night") }.associateWith { checkNotNull(saved(it, of(it))) }
        val fresh = mutableMapOf<String, File>()
        try {
            for (name in new.keys) fresh[name] = file(name).fresh(copied(of(name)))
            trial?.delete()
            trial = null
            for (dark in listOf(false, true)) if (place(dark) in names) shelve(dark) { from, to -> to.renew(copied(from)) }
            for ((name, it) in fresh) file(name).become(it)
        } finally { fresh.values.forEach(File::delete) }
        for (name in fresh.keys) {
            val known = runCatching { File(folder, kept(name).name).takeIf(File::exists)?.copyTo(kept(name), true) }.getOrNull()
            prefs.edit { putString(kept(name).name, if (known == null) null else "${file(name).lastModified()}") }
        }
        for (name in names) new[name]?.let { set(name, it) } ?: forget(name)
        val known = walls.map { was -> Wall.entries.find { it.name == was } }
        if (days) came(false, known.getOrNull(0))
        came(true, known.getOrNull(1))
        tidy(names)
    } }

    /** Whether dark mode has a wallpaper to itself. */
    val nights get() = file("night").exists()

    /** Shows the phone's own wallpaper, once it has been given one from here. Ours for the day would only take its place again. */
    suspend fun follow(dark: Boolean, kept: Boolean = true) = hang(kept) { Trial((if (dark) NAMES else NAMES - "night").associateWith { null }) }

    suspend fun remove(dark: Boolean) = turn.withLock { withContext(Dispatchers.IO) { take(dark) } }

    private fun take(dark: Boolean) {
        shelve(dark) { from, to -> from.renameTo(to) }
        forget(place(dark))
        if (!dark) forget("late")
        came(dark, null)
    }

    /**
     * Gives the phone the same wallpaper, so that Recents and the rest match. Slow, so only while nobody is looking.
     * With a picture for dark mode alone, the phone keeps its own for the day.
     */
    suspend fun share(dark: Boolean) = sharing.withLock { withContext(Dispatchers.IO) {
        val day = file("day").takeIf(File::exists) ?: return@withContext
        val from = (if (dark) listOf("night", "late") else emptyList()).map(::file).find(File::exists) ?: day
        val key = from.name + from.lastModified()
        if (prefs.getString("shared", null) == key) return@withContext
        runCatching {
            // It has a new number long before we are told which. Until then it must not pass for one chosen in Android.
            prefs.edit { remove("sharedId") }
            val id = from.inputStream().use { manager.setStream(it, null, true, FLAG_SYSTEM) }
            prefs.edit { putString("shared", key).putInt("sharedId", id).putLong("sharedOn", since) }
        }
    } }

    private fun accent(of: WallpaperColors): Color {
        val main = listOfNotNull(of.primaryColor, of.secondaryColor, of.tertiaryColor).map { it.toArgb() }
        return Color(main.firstOrNull { Lab(it).chroma > .05f } ?: main[0])
    }

    /** Whether light ink stands out better from [behind], and how much veil it still needs. */
    private fun stand(behind: List<Color>, night: Boolean): Pair<Boolean, Float> {
        // How well the clock stands out from the fifth that is worst for it.
        fun clear(dark: Boolean, veil: Float): Float {
            val ink = if (dark) .64f else .05f
            fun under(part: Float) = part + ((if (dark) 0 else 1) - part) * veil
            return behind.map { Color(under(it.red), under(it.green), under(it.blue)).luminance() }
                .map { (max(it, ink) + .05f) / (min(it, ink) + .05f) }.sorted()[behind.size / 5]
        }
        fun veil(dark: Boolean) = (0..14).map { it * .05f }.firstOrNull { clear(dark, it) >= 2.2f } ?: 1f
        val light = veil(false)
        val deep = veil(true)
        // The less it has to be covered up, the better.
        val dark = if (deep == light) clear(true, 0f) * (if (night) 1.4f else 1f) > clear(false, 0f) else deep - (if (night) .1f else 0f) < light
        return dark to (if (dark) deep else light).coerceAtMost(.45f)
    }

    /** The least dark over [soft] that keeps white words clear of all but its few brightest spots. */
    private fun shade(soft: Bitmap): Float {
        val light = IntArray(soft.width * soft.height).also { soft.getPixels(it, 0, soft.width, 0, 0, soft.width, soft.height) }.map { Color(it) }
            .sortedBy { it.luminance() }.let { it[it.size * 19 / 20] }
        fun under(part: Float, by: Float) = part + (.08f - part) * by
        return (35..70 step 5).map { it / 100f }.firstOrNull { Color(under(light.red, it), under(light.green, it), under(light.blue, it)).luminance() < .14f } ?: .7f
    }

    private fun picture(photo: Bitmap, night: Boolean): Picture {
        val small = photo.scale(54, (54f * photo.height / photo.width).roundToInt().coerceIn(4, 540))
        val sky = small.height / 4
        fun Bitmap.rows(from: Int, to: Int) = List((to - from) * width / 3) { it * 3 }.map { Color(getPixel(it % width, from + it / width)) }
        // Judged by where the clock and the dock are, not the sky above them.
        val (dark, veil) = stand(small.rows(sky, small.height), night)
        val shade = Paint().apply { color = (if (dark) Color.Black else Color.White).copy(alpha = veil).toArgb() }
        fun Bitmap.veiled() = if (veil == 0f) this else copy(Bitmap.Config.ARGB_8888, true).also { Canvas(it).drawPaint(shade) }
        // Straight to where the screen is drawn from. Otherwise the first frame has to take it there, and there are two of it.
        val sharp = photo.veiled().run { copy(Bitmap.Config.HARDWARE, false) ?: this }
        val accent = accent(WallpaperColors.fromBitmap(photo))
        val pale = small.veiled()
        val (high, haze) = stand(pale.rows(0, sky), night)
        val soft = blur(pale)
        return Picture(sharp.asImageBitmap(), soft.asImageBitmap(), accent, second(accent, strongest(small), dark, high), dark, high = high, haze = haze, shade = shade(soft))
    }
}

/** How wide and how tall a wallpaper has to be here, held upright. */
fun Context.screen() = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds.run { minOf(width(), height()) to maxOf(width(), height()) }

/** The picture in [file], at one [part] of its size. Whoever made it, one that is much too big for any screen is not opened. */
fun opened(file: File, part: Int = 1): Bitmap? {
    val about = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, about)
    if (about.outWidth.toLong() * about.outHeight > MOST) return null
    return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = part })
}
private const val MOST = 32_000_000

/** On a phone a picture may be where only the graphics chip gets at it. Nothing in memory can draw that. */
fun Bitmap.readable(): Bitmap = if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) else this

/** One at a time, even if Android has rebuilt the home screen in between. */
private val sharing = Mutex()

/** The colours of [image] that there is enough of, the strongest first. */
private fun strongest(image: Bitmap): List<Color> {
    val a = FloatArray(24)
    val b = FloatArray(24)
    val much = FloatArray(24)
    for (y in 0 until image.height) for (x in 0 until image.width) {
        val lab = Lab(image.getPixel(x, y))
        if (lab.chroma < .04f) continue
        val bin = (lab.hue / 15).toInt().coerceAtMost(23)
        a[bin] += lab.a * lab.chroma
        b[bin] += lab.b * lab.chroma
        much[bin] += lab.chroma
    }
    return much.indices.filter { much[it] > image.width * image.height * .0012f }.sortedByDescending { much[it] }.map { oklch(.6f, .15f, hue(a[it], b[it])) }
}

/** Three passes of a plain average in each direction come close to a soft lens. */
private fun blur(image: Bitmap): Bitmap {
    val w = image.width
    val h = image.height
    var from = IntArray(w * h).also { image.getPixels(it, 0, w, 0, 0, w, h) }
    repeat(6) { pass ->
        val dx = if (pass % 2 == 0) 1 else 0
        val to = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0
            var g = 0
            var b = 0
            for (i in -REACH..REACH) {
                val c = from[(y + i * (1 - dx)).coerceIn(0, h - 1) * w + (x + i * dx).coerceIn(0, w - 1)]
                r += c shr 16 and 255
                g += c shr 8 and 255
                b += c and 255
            }
            val n = 2 * REACH + 1
            to[y * w + x] = (255 shl 24) or (r / n shl 16) or (g / n shl 8) or b / n
        }
        from = to
    }
    return Bitmap.createBitmap(from, w, h, Bitmap.Config.ARGB_8888)
}

private const val REACH = 2

fun DrawScope.cover(image: ImageBitmap, area: Size, at: Offset) = translate(at.x, at.y) { cover(image, area) }

fun DrawScope.cover(image: ImageBitmap, area: Size, zoom: Float = 1f, alpha: Float = 1f) {
    val scale = max(area.width / image.width, area.height / image.height) * zoom
    withTransform({
        translate((area.width - image.width * scale) / 2, (area.height - image.height * scale) / 2)
        scale(scale, scale, Offset.Zero)
    }) { drawImage(image, alpha = alpha, filterQuality = FilterQuality.Medium) }
}

/** How far the wallpaper has gone quiet behind a list, and how close it has come. */
val Stage.quiet get() = max(smooth(0f, .7f, motion.open), smooth(0f, .8f, motion.out))
val Stage.zoom get() = lerp(1.05f, 1f, motion.arrived.coerceAtMost(1f)) + quiet * .04f

/** The wallpaper there was [before] this one, and how far this one has come up through it. */
class Change(var before: Brushes?) {
    val come = Animatable(if (before == null) 1f else 0f)
}

@Composable
fun change(picture: Picture?): Change {
    val last = remember { arrayOf(picture) }
    val change = remember(picture) { Change(last[0]?.takeIf { it !== picture && it.sharp != null }?.let(::Brushes)).also { last[0] = picture } }
    LaunchedEffect(change) {
        change.come.animateTo(1f, tween(450))
        change.before = null
    }
    return change
}

/** Behind everything: the wallpaper or, as far as it is [bare], the [ground]. It goes quiet behind a list, in the light or the dark of the [page]. */
@Composable
fun Backdrop(picture: Picture?, change: Change, ground: () -> Palette, bare: () -> Float, stage: Stage, page: Palette, out: () -> Float, light: () -> Light) = Drawing(Modifier.fillMaxSize()) {
    val come = change.come.value
    if (come < 1) change.before?.picture?.run { sharp?.let { scene(this, it, stage, 1f, out()) } }
    behind(picture, bare(), stage, page, come, out(), light().far)
    if (bare() > 0) drawRect(ground().ground, alpha = bare() * (1 - stage.quiet))
}

private fun DrawScope.behind(picture: Picture?, bare: Float, stage: Stage, page: Palette, come: Float, out: Float, tone: Color) {
    val quiet = stage.quiet
    if (bare == 1f) return drawRect(page.ground)
    val sharp = picture?.sharp
    val soft = picture?.soft
    if (sharp == null || soft == null) {
        if (picture != null) drawRect(if (picture.dark) Color.Black else Color.White, alpha = picture.veil)
        return drawRect(page.ground, alpha = (if (page.dark && picture != null) picture.shade else .92f) * quiet)
    }
    if (quiet < 1) scene(picture, sharp, stage, come, out)
    if (quiet < 1 && out > 0) for ((far, much) in picture.fars()) scene(picture, far, stage, come * out * much, out)
    if (quiet > 0) translate(0f, -stage.lift) { cover(soft, size, stage.zoom, quiet) }
    if (tone != Color.White) drawRect(tone, blendMode = BlendMode.Modulate)
    if (quiet > 0) translate(0f, -stage.lift) { drawRect(page.ground, alpha = (if (page.dark) picture.shade else if (picture.dark) .86f else .55f) * quiet) }
}

/** The veil high up on [picture], for the smallest clock. */
fun DrawScope.haze(picture: Picture, alpha: Float) {
    val veil = (if (picture.high) Color.Black else Color.White).copy(alpha = picture.haze * alpha)
    if (veil.alpha > 0) drawRect(Brush.verticalGradient(.5f to veil, 1f to veil.copy(alpha = 0f), endY = size.height * .45f))
}

/** While the clock is being changed the whole scene stands higher. Its reflection fills the gap. */
private fun DrawScope.scene(picture: Picture, image: ImageBitmap, stage: Stage, alpha: Float, out: Float) {
    val up = stage.lift
    if (up == 0f && picture.bent.draw(this, image, size.under(image.asAndroidBitmap(), stage.zoom), stage, picture.stands(out), alpha)) return
    translate(0f, -up) { cover(image, size, stage.zoom, alpha) }
    if (up > 0) clipRect(top = size.height - up) {
        withTransform({
            translate(0f, size.height * 2 - up)
            scale(1f, -1f, Offset.Zero)
        }) { cover(image, size, stage.zoom, alpha) }
    }
}
